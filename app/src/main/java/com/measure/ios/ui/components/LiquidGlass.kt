package com.measure.ios.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.measure.ios.ui.theme.MeasureColors

@Composable
fun LiquidGlassCircleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.90f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "glassButtonScale"
    )

    val glassBrush = remember {
        Brush.verticalGradient(
            colors = listOf(
                Color(0x5E2C2C2E),
                Color(0x461C1C1E)
            )
        )
    }

    val rimBrush = remember {
        Brush.linearGradient(
            colors = listOf(
                MeasureColors.GlassRimTop,
                MeasureColors.GlassRimBottom,
                Color(0x36FFFFFF)
            )
        )
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .scale(scale)
            .clip(CircleShape)
            .background(glassBrush)
            .border(width = 1.dp, brush = rimBrush, shape = CircleShape)
            .then(
                if (onLongClick != null) {
                    Modifier.pointerInput(enabled) {
                        detectTapGestures(
                            onTap = { if (enabled) onClick() },
                            onLongPress = { if (enabled) onLongClick() }
                        )
                    }
                } else {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = enabled,
                        onClick = onClick
                    )
                }
            )
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxSize()
        ) {
            content()
        }
    }
}

@Composable
fun ShutterButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val innerScale by animateFloatAsState(
        targetValue = if (isPressed) 0.84f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessHigh
        ),
        label = "shutterScale"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(58.dp)
            .clip(CircleShape)
            .background(Color(0x441C1C1E))
            .border(
                width = 2.5.dp,
                color = Color(0x8CFFFFFF),
                shape = CircleShape
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .scale(innerScale)
                .clip(CircleShape)
                .background(MeasureColors.PureWhite)
        )
    }
}

enum class MeasureTab {
    MEASURE, LEVEL
}

@Composable
fun LiquidGlassSegmentedPill(
    selectedTab: MeasureTab,
    onSelectTab: (MeasureTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val pillShape = RoundedCornerShape(30.dp)
    val rimBrush = remember {
        Brush.linearGradient(
            colors = listOf(
                MeasureColors.GlassRimTop,
                MeasureColors.GlassRimBottom,
                Color(0x38FFFFFF)
            )
        )
    }

    BoxWithConstraints(
        modifier = modifier
            .width(214.dp)
            .height(58.dp)
            .clip(pillShape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0x662C2C2E),
                        Color(0x521C1C1E)
                    )
                )
            )
            .border(1.dp, rimBrush, pillShape)
            .padding(4.dp)
    ) {
        val segmentWidth = maxWidth / 2
        val thumbOffset by animateDpAsState(
            targetValue = if (selectedTab == MeasureTab.MEASURE) 0.dp else segmentWidth,
            animationSpec = spring(
                dampingRatio = 0.78f,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "pillThumbOffset"
        )

        // Sliding Liquid Glass Thumb
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .width(segmentWidth)
                .fillMaxHeight()
                .clip(RoundedCornerShape(26.dp))
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0x42FFFFFF),
                            Color(0x22FFFFFF)
                        )
                    )
                )
                .border(
                    width = 0.75.dp,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color(0x70FFFFFF),
                            Color(0x18FFFFFF)
                        )
                    ),
                    shape = RoundedCornerShape(26.dp)
                )
        )

        Row(modifier = Modifier.fillMaxSize()) {
            // Measure Tab
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(26.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onSelectTab(MeasureTab.MEASURE) }
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    RulerGlyph(
                        color = if (selectedTab == MeasureTab.MEASURE) Color.White else Color.White.copy(alpha = 0.62f),
                        modifier = Modifier.size(width = 26.dp, height = 14.dp)
                    )
                    Text(
                        text = "测距仪",
                        color = if (selectedTab == MeasureTab.MEASURE) Color.White else Color.White.copy(alpha = 0.62f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }

            // Level Tab
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(26.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onSelectTab(MeasureTab.LEVEL) }
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    SpiritLevelGlyph(
                        color = if (selectedTab == MeasureTab.LEVEL) Color.White else Color.White.copy(alpha = 0.62f),
                        modifier = Modifier.size(width = 26.dp, height = 14.dp)
                    )
                    Text(
                        text = "水平仪",
                        color = if (selectedTab == MeasureTab.LEVEL) Color.White else Color.White.copy(alpha = 0.62f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun RulerGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = color,
            topLeft = Offset(0f, h * 0.1f),
            size = Size(w, h * 0.8f),
            cornerRadius = CornerRadius(h * 0.18f, h * 0.18f)
        )
        // Cutout tick marks in dark negative space
        val tickColor = Color(0xCC1C1C1E)
        val count = 7
        val step = w / (count + 1)
        for (i in 1..count) {
            val x = step * i
            val tickH = if (i % 2 == 1) h * 0.42f else h * 0.28f
            drawLine(
                color = tickColor,
                start = Offset(x, h * 0.1f),
                end = Offset(x, h * 0.1f + tickH),
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun SpiritLevelGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = color,
            topLeft = Offset(0f, h * 0.12f),
            size = Size(w, h * 0.76f),
            cornerRadius = CornerRadius(h * 0.22f, h * 0.22f)
        )
        val dark = Color(0xCC1C1C1E)
        // Center bubble window
        drawRoundRect(
            color = dark,
            topLeft = Offset(w * 0.28f, h * 0.26f),
            size = Size(w * 0.44f, h * 0.48f),
            cornerRadius = CornerRadius(h * 0.2f, h * 0.2f),
            style = Stroke(width = 1.3.dp.toPx())
        )
        drawCircle(
            color = dark,
            radius = h * 0.16f,
            center = Offset(w * 0.5f, h * 0.5f)
        )
    }
}
