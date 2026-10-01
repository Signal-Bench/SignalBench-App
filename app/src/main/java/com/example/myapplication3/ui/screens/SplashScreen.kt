package com.example.myapplication3.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
fun SplashScreen(
    isReconnecting: Boolean,
    onSplashComplete: () -> Unit
) {
    var loadingProgress by remember { mutableStateOf(0f) }
    
    LaunchedEffect(Unit) {
        val animationTime = 2500L
        val frames = 60
        val delayTime = animationTime / frames
        for (i in 0..frames) {
            loadingProgress = i.toFloat() / frames
            delay(delayTime)
        }
        onSplashComplete()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "SignalBench",
            style = MaterialTheme.typography.displayLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        
        Spacer(modifier = Modifier.height(48.dp))
        
        SquareWaveLoader(progress = loadingProgress, color = MaterialTheme.colorScheme.secondary)
        
        Spacer(modifier = Modifier.height(48.dp))
        
        Text(
            text = if (isReconnecting) "Attempting to connect to most recent device..." else "Welcome to SignalBench!",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun SquareWaveLoader(progress: Float, color: Color) {
    Canvas(
        modifier = Modifier
            .width(200.dp)
            .height(50.dp)
    ) {
        val path = Path()
        val waveWidth = size.width / 4
        val waveHeight = size.height
        val totalLength = size.width
        val currentDrawLength = totalLength * progress
        
        var currentX = 0f
        var isHigh = false
        
        path.moveTo(currentX, waveHeight)
        
        while (currentX < currentDrawLength) {
            val segmentStart = currentX
            val segmentEnd = minOf(segmentStart + waveWidth, currentDrawLength)
            
            // Draw horizontal line
            path.lineTo(segmentEnd, if (isHigh) 0f else waveHeight)
            
            // Draw vertical line if we hit the edge of a wave and we're not at the very end of our draw length
            if (segmentEnd == segmentStart + waveWidth && segmentEnd < currentDrawLength) {
                isHigh = !isHigh
                path.lineTo(segmentEnd, if (isHigh) 0f else waveHeight)
            }
            
            currentX = segmentEnd
        }

        drawPath(
            path = path,
            color = color,
            style = Stroke(width = 4.dp.toPx())
        )
    }
}