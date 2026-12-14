package com.measure.ios.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.measure.ios.level.LevelSensorEngine
import com.measure.ios.ui.theme.MeasureColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun LevelScreen(
    sensorEngine: LevelSensorEngine,
    modifier: Modifier = Modifier
) {
    val state by sensorEngine.state.collectAsState()

    DisposableEffect(sensorEngine) {
        sensorEngine.start()
        onDispose { sensorEngine.stop() }
    }

    val targetBg = when {
        state.isZeroLocked -> MeasureColors.LevelGreen
        state.hasRelativeZero -> MeasureColors.LevelRed
        else -> MeasureColors.PureBlack
    }

    val bgColor by animateColorAsState(
        targetValue = targetBg,
        animationSpec = tween(durationMillis = 220),
        label = "levelBg"
    )

    val animOffX by animateFloatAsState(
        targetValue = state.offsetXNorm,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "offX"
    )
    val animOffY by animateFloatAsState(
        targetValue = state.offsetYNorm,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "offY"
    )
    val animTilt by animateFloatAsState(
        targetValue = state.horizonTiltDeg,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
        label = "tilt"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .background(bgColor)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { sensorEngine.toggleRelativeZero() },
                    onLongPress = { sensorEngine.toggleSeismograph() }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f

            if (state.isFlatMode) {
                val circleR = 98.dp.toPx()
                val maxTravel = 110.dp.toPx()

                // Fixed reference circle
                drawCircle(
                    color = Color.White.copy(alpha = 0.24f),
                    radius = circleR,
                    center = Offset(cx, cy),
                    style = Stroke(width = 1.5.dp.toPx())
                )

                // Moving bubble circle 1
                val p1 = Offset(cx + animOffX * maxTravel, cy + animOffY * maxTravel)
                drawCircle(
                    color = Color.White.copy(alpha = if (state.isZeroLocked) 0.45f else 0.28f),
                    radius = circleR,
                    center = p1
                )

                // Opposing bubble circle 2
                val p2 = Offset(cx - animOffX * maxTravel, cy - animOffY * maxTravel)
                drawCircle(
                    color = Color.White.copy(alpha = if (state.isZeroLocked) 0.45f else 0.28f),
                    radius = circleR,
                    center = p2
                )

                // Hairline center crosshairs
                val crossLen = 14.dp.toPx()
                drawLine(
                    color = Color.White.copy(alpha = 0.7f),
                    start = Offset(cx - crossLen, cy),
                    end = Offset(cx + crossLen, cy),
                    strokeWidth = 1.2.dp.toPx()
                )
                drawLine(
                    color = Color.White.copy(alpha = 0.7f),
                    start = Offset(cx, cy - crossLen),
                    end = Offset(cx, cy + crossLen),
                    strokeWidth = 1.2.dp.toPx()
                )

                // Hidden Seismograph Ring (Long-press discovery)
                if (state.showSeismograph && state.seismographRing.isNotEmpty()) {
                    val ringR = circleR + 28.dp.toPx()
                    val path = Path()
                    val samples = state.seismographRing
                    val n = samples.size
                    for (i in 0 until n) {
                        val theta = (i.toFloat() / n) * 2f * PI.toFloat()
                        val amp = samples[i] * 26.dp.toPx()
                        val r = ringR + amp
                        val x = cx + cos(theta) * r
                        val y = cy + sin(theta) * r
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    path.close()
                    drawPath(
                        path = path,
                        color = Color.White.copy(alpha = 0.78f),
                        style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            } else {
                // Upright / Edge Inclinometer Mode: split horizon plane
                rotate(degrees = -animTilt, pivot = Offset(cx, cy)) {
                    drawRect(
                        color = Color.White.copy(alpha = 0.16f),
                        topLeft = Offset(-size.width, cy),
                        size = androidx.compose.ui.geometry.Size(size.width * 3f, size.height * 2f)
                    )
                    drawLine(
                        color = Color.White.copy(alpha = 0.85f),
                        start = Offset(-size.width, cy),
                        end = Offset(size.width * 2f, cy),
                        strokeWidth = 2.dp.toPx()
                    )
                }

                // Fixed horizontal 0° reference ticks at left & right edges
                val tickW = 28.dp.toPx()
                drawLine(
                    color = Color.White.copy(alpha = 0.9f),
                    start = Offset(0f, cy),
                    end = Offset(tickW, cy),
                    strokeWidth = 2.dp.toPx()
                )
                drawLine(
                    color = Color.White.copy(alpha = 0.9f),
                    start = Offset(size.width - tickW, cy),
                    end = Offset(size.width, cy),
                    strokeWidth = 2.dp.toPx()
                )
            }
        }

        // Crisp Tabular Degree Readout (only numbers, zero explanatory labels)
        val roundedDeg = abs(state.displayAngleDeg).roundToInt()
        val sign = if (!state.isFlatMode && state.displayAngleDeg < -0.5f) "-" else ""
        Text(
            text = "$sign${roundedDeg}°",
            color = Color.White,
            fontSize = 84.sp,
            fontWeight = FontWeight.Thin,
            letterSpacing = (-2).sp
        )
    }
}
