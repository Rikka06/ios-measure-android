package com.measure.ios.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.provider.MediaStore
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.measure.ios.ar.ArSurfaceView
import com.measure.ios.ar.ArUiState
import com.measure.ios.ar.CameraBackend
import com.measure.ios.ar.FallbackCameraView
import com.measure.ios.ar.HybridMeasureController
import com.measure.ios.ar.ProportionGlyph
import com.measure.ios.audio.TactileAudioEngine
import com.measure.ios.ui.components.LiquidGlassCircleButton
import com.measure.ios.ui.components.ShutterButton
import com.measure.ios.ui.theme.MeasureColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeasureScreen(
    controller: HybridMeasureController,
    audioEngine: TactileAudioEngine,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    val uiState by controller.uiState.collectAsState()
    val backend by controller.backend.collectAsState()

    var arSurfaceViewRef by remember { mutableStateOf<ArSurfaceView?>(null) }
    var fallbackCameraRef by remember { mutableStateOf<FallbackCameraView?>(null) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var shutterFlash by remember { mutableStateOf(false) }

    val statusPad = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navPad = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    DisposableEffect(lifecycleOwner, backend) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    controller.onResume()
                    arSurfaceViewRef?.onResume()
                    fallbackCameraRef?.startPreview()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    arSurfaceViewRef?.onPause()
                    fallbackCameraRef?.stopPreview()
                    controller.onPause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        controller.onResume()
        arSurfaceViewRef?.onResume()
        fallbackCameraRef?.startPreview()

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            arSurfaceViewRef?.onPause()
            fallbackCameraRef?.stopPreview()
            controller.onPause()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Live Camera Feed: ARCore Primary OR Universal Camera2 Fallback
        when (backend) {
            CameraBackend.ARCORE -> {
                AndroidView(
                    factory = { ctx ->
                        ArSurfaceView(ctx, controller.arController).also { view ->
                            arSurfaceViewRef = view
                            view.onResume()
                        }
                    },
                    onRelease = { view ->
                        view.onPause()
                        if (arSurfaceViewRef === view) arSurfaceViewRef = null
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { size ->
                            controller.setViewport(size.width, size.height)
                        }
                )
            }

            CameraBackend.CAMERA2_IMU -> {
                AndroidView(
                    factory = { ctx ->
                        FallbackCameraView(
                            context = ctx,
                            onIntrinsicsReady = { vFov -> controller.setCameraVerticalFov(vFov) }
                        ).also { view ->
                            fallbackCameraRef = view
                            view.startPreview()
                        }
                    },
                    onRelease = { view ->
                        view.stopPreview()
                        if (fallbackCameraRef === view) fallbackCameraRef = null
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { size ->
                            controller.setViewport(size.width, size.height)
                        }
                )
            }
        }

        // 3D Projected Measurement Overlay Canvas
        MeasurementOverlayCanvas(
            uiState = uiState,
            modifier = Modifier.fillMaxSize()
        )

        // Floating Dimension Pills (Segments)
        val density = LocalDensity.current
        uiState.segments.forEach { seg ->
            val pillText = uiState.unit.formatLength(seg.lengthMeters)
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = (seg.midPoint.x - with(density) { 42.dp.toPx() }).roundToInt(),
                            y = (seg.midPoint.y - with(density) { 15.dp.toPx() }).roundToInt()
                        )
                    }
                    .clip(RoundedCornerShape(14.dp))
                    .background(MeasureColors.PillBackground)
                    .pointerInput(seg.id) {
                        detectTapGestures(
                            onTap = { controller.cycleUnit() },
                            onDoubleTap = { controller.toggleVernierOnSegment(seg.id) }
                        )
                    }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = pillText,
                    color = MeasureColors.PillText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Live Preview Pill
        val previewLen = uiState.reticle.previewLengthMeters
        val pStart = uiState.reticle.previewStartScreen
        val pEnd = uiState.reticle.previewEndScreen
        if (previewLen != null && pStart != null && pEnd != null && previewLen > 0.005f) {
            val mid = Offset((pStart.x + pEnd.x) * 0.5f, (pStart.y + pEnd.y) * 0.5f)
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = (mid.x - with(density) { 42.dp.toPx() }).roundToInt(),
                            y = (mid.y - with(density) { 15.dp.toPx() }).roundToInt()
                        )
                    }
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (uiState.reticle.isRightAngleSnap || uiState.reticle.isRoundIntervalSnap) {
                            MeasureColors.MeasureYellow
                        } else {
                            MeasureColors.PillBackground
                        }
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = uiState.unit.formatLength(previewLen),
                    color = MeasureColors.PillText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Closed Polygon Area / Volume Pills
        uiState.polygons.forEach { poly ->
            val label = if (poly.volumeCubicMeters != null) {
                String.format("%.1f L", poly.volumeCubicMeters * 1000f)
            } else {
                val base = uiState.unit.formatArea(poly.areaSqMeters)
                when (poly.proportionGlyph) {
                    ProportionGlyph.GOLDEN_RATIO -> "$base · φ"
                    ProportionGlyph.SQUARE -> "$base · 1:1"
                    ProportionGlyph.NONE -> base
                }
            }
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = (poly.centroid.x - with(density) { 46.dp.toPx() }).roundToInt(),
                            y = (poly.centroid.y - with(density) { 16.dp.toPx() }).roundToInt()
                        )
                    }
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        if (poly.proportionGlyph != ProportionGlyph.NONE) {
                            MeasureColors.MeasureYellow
                        } else {
                            MeasureColors.PillBackground
                        }
                    )
                    .clickable { controller.cycleUnit() }
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                Text(
                    text = label,
                    color = MeasureColors.PillText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Center Perspective-Tilted iOS Reticle
        CenterPerspectiveReticle(
            tiltX = uiState.reticle.tiltXDeg,
            tiltY = uiState.reticle.tiltYDeg,
            isTracking = uiState.reticle.isTrackingPlane,
            isSnapped = uiState.reticle.isSnappedToPoint,
            isRightAngle = uiState.reticle.isRightAngleSnap,
            modifier = Modifier.align(Alignment.Center)
        )

        // Top Bar: List (left) & Trash (right)
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = statusPad + 12.dp, start = 18.dp, end = 18.dp)
                .align(Alignment.TopCenter)
        ) {
            LiquidGlassCircleButton(
                onClick = { showHistorySheet = true },
                size = 44.dp
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.FormatListBulleted,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }

            LiquidGlassCircleButton(
                onClick = { controller.clearAll() },
                size = 44.dp,
                enabled = uiState.hasAnyMeasurement
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = if (uiState.hasAnyMeasurement) Color.White else Color.White.copy(alpha = 0.45f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        // Bottom Controls Row: Undo (left), + (center), Shutter (right)
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(bottom = navPad + 86.dp, start = 24.dp, end = 24.dp)
        ) {
            LiquidGlassCircleButton(
                onClick = { controller.undo() },
                size = 50.dp,
                enabled = uiState.canUndo
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Undo,
                    contentDescription = null,
                    tint = if (uiState.canUndo) Color.White else Color.White.copy(alpha = 0.4f),
                    modifier = Modifier.size(24.dp)
                )
            }

            LiquidGlassCircleButton(
                onClick = { controller.addOrClosePoint() },
                onLongClick = if (uiState.canExtrudeActivePolygon) {
                    { controller.startExtrusionIfPossible() }
                } else null,
                size = 74.dp
            ) {
                Icon(
                    imageVector = if (uiState.isExtruding) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.Add,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(38.dp)
                )
            }

            ShutterButton(
                onClick = {
                    audioEngine.playShutter()
                    coroutineScope.launch {
                        shutterFlash = true
                        delay(110L)
                        shutterFlash = false
                    }
                    when (backend) {
                        CameraBackend.ARCORE -> arSurfaceViewRef?.captureCameraFrame { bmp ->
                            saveCompositeSnapshot(context, bmp, uiState)
                        }
                        CameraBackend.CAMERA2_IMU -> fallbackCameraRef?.captureFrame { bmp ->
                            saveCompositeSnapshot(context, bmp, uiState)
                        }
                    }
                }
            )
        }

        // Brief shutter flash
        AnimatedVisibility(
            visible = shutterFlash,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.White.copy(alpha = 0.65f))
            )
        }
    }

    // Minimalist History Sheet (Zero explanatory text)
    if (showHistorySheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showHistorySheet = false },
            sheetState = sheetState,
            containerColor = Color(0xEB1C1C1E),
            contentColor = Color.White
        ) {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(280.dp)
            ) {
                items(uiState.history, key = { it.id }) { item ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0x24FFFFFF))
                            .border(0.75.dp, Color(0x38FFFFFF), RoundedCornerShape(16.dp))
                            .clickable {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("M", item.label))
                                audioEngine.playSnapDetent(false)
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Text(
                            text = item.label,
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.65f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun CenterPerspectiveReticle(
    tiltX: Float,
    tiltY: Float,
    isTracking: Boolean,
    isSnapped: Boolean,
    isRightAngle: Boolean,
    modifier: Modifier = Modifier
) {
    val ringScale by animateFloatAsState(
        targetValue = when {
            isSnapped -> 0.72f
            isTracking -> 1f
            else -> 1.15f
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "reticleScale"
    )

    val ringColor = when {
        isRightAngle -> MeasureColors.MeasureYellow
        isSnapped -> MeasureColors.MeasureYellow
        isTracking -> Color.White
        else -> Color.White.copy(alpha = 0.45f)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(136.dp)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    rotationX = tiltX
                    rotationY = tiltY
                    scaleX = ringScale
                    scaleY = ringScale
                    cameraDistance = 12f * density
                }
        ) {
            val strokeW = 4.5.dp.toPx()
            val inset = strokeW
            val arcSize = size.copy(width = size.width - inset * 2, height = size.height - inset * 2)
            val topLeft = Offset(inset, inset)

            drawArc(
                color = ringColor,
                startAngle = -158f,
                sweepAngle = 124f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeW, cap = StrokeCap.Round)
            )
            drawArc(
                color = ringColor,
                startAngle = 22f,
                sweepAngle = 124f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeW, cap = StrokeCap.Round)
            )
        }

        Box(
            modifier = Modifier
                .size(if (isSnapped) 10.dp else 7.dp)
                .clip(CircleShape)
                .background(if (isSnapped) MeasureColors.MeasureYellow else Color.White)
        )
    }
}

@Composable
private fun MeasurementOverlayCanvas(
    uiState: ArUiState,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        uiState.polygons.forEach { poly ->
            if (poly.vertices.size >= 3) {
                val fillPath = Path().apply {
                    moveTo(poly.vertices[0].x, poly.vertices[0].y)
                    for (i in 1 until poly.vertices.size) {
                        lineTo(poly.vertices[i].x, poly.vertices[i].y)
                    }
                    close()
                }
                drawPath(
                    path = fillPath,
                    color = if (poly.proportionGlyph != ProportionGlyph.NONE) {
                        MeasureColors.PolygonFillGolden
                    } else {
                        MeasureColors.PolygonFill
                    }
                )

                if (poly.extrudedTopVertices.size == poly.vertices.size) {
                    val topPath = Path().apply {
                        moveTo(poly.extrudedTopVertices[0].x, poly.extrudedTopVertices[0].y)
                        for (i in 1 until poly.extrudedTopVertices.size) {
                            lineTo(poly.extrudedTopVertices[i].x, poly.extrudedTopVertices[i].y)
                        }
                        close()
                    }
                    drawPath(
                        path = topPath,
                        color = MeasureColors.MeasureYellow.copy(alpha = 0.85f),
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                    for (i in poly.vertices.indices) {
                        drawLine(
                            color = Color.White.copy(alpha = 0.65f),
                            start = poly.vertices[i],
                            end = poly.extrudedTopVertices[i],
                            strokeWidth = 2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                        )
                    }
                }
            }
        }

        uiState.segments.forEach { seg ->
            drawLine(
                color = Color.Black.copy(alpha = 0.28f),
                start = seg.start + Offset(0f, 2f),
                end = seg.end + Offset(0f, 2f),
                strokeWidth = 5.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawLine(
                color = Color.White,
                start = seg.start,
                end = seg.end,
                strokeWidth = 3.5.dp.toPx(),
                cap = StrokeCap.Round
            )

            if (seg.showVernierRuler) {
                val dx = seg.end.x - seg.start.x
                val dy = seg.end.y - seg.start.y
                val pxLen = hypot(dx, dy)
                if (pxLen > 40f) {
                    val nx = -dy / pxLen
                    val ny = dx / pxLen
                    val totalCm = (seg.lengthMeters * 100f).roundToInt().coerceIn(1, 200)
                    for (i in 0..totalCm) {
                        val t = i.toFloat() / totalCm.toFloat()
                        val bx = seg.start.x + dx * t
                        val by = seg.start.y + dy * t
                        val tickLen = when {
                            i % 10 == 0 -> 14.dp.toPx()
                            i % 5 == 0 -> 10.dp.toPx()
                            else -> 5.dp.toPx()
                        }
                        drawLine(
                            color = MeasureColors.MeasureYellow.copy(alpha = 0.9f),
                            start = Offset(bx, by),
                            end = Offset(bx + nx * tickLen, by + ny * tickLen),
                            strokeWidth = if (i % 10 == 0) 2.dp.toPx() else 1.2.dp.toPx()
                        )
                    }
                }
            }

            drawCircle(color = Color.White, radius = 6.dp.toPx(), center = seg.start)
            drawCircle(color = Color.White, radius = 6.dp.toPx(), center = seg.end)
        }

        uiState.activePointScreen?.let { pt ->
            drawCircle(color = Color.White, radius = 7.dp.toPx(), center = pt)
        }

        val pStart = uiState.reticle.previewStartScreen
        val pEnd = uiState.reticle.previewEndScreen
        if (pStart != null && pEnd != null) {
            val lineColor = if (uiState.reticle.isRightAngleSnap || uiState.reticle.isRoundIntervalSnap) {
                MeasureColors.MeasureYellow
            } else {
                Color.White.copy(alpha = 0.9f)
            }
            drawLine(
                color = lineColor,
                start = pStart,
                end = pEnd,
                strokeWidth = 3.dp.toPx(),
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 12f))
            )

            if (uiState.reticle.isRightAngleSnap) {
                val angle = atan2(pEnd.y - pStart.y, pEnd.x - pStart.x)
                val r = 18.dp.toPx()
                val p1 = Offset(pStart.x + cos(angle) * r, pStart.y + sin(angle) * r)
                val p2 = Offset(
                    pStart.x + cos(angle + Math.PI.toFloat() / 2f) * r,
                    pStart.y + sin(angle + Math.PI.toFloat() / 2f) * r
                )
                drawLine(color = MeasureColors.MeasureYellow, start = p1, end = p2, strokeWidth = 2.dp.toPx())
            }
        }
    }
}

private fun saveCompositeSnapshot(
    context: Context,
    cameraBitmap: Bitmap,
    uiState: ArUiState
) {
    val result = cameraBitmap.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = AndroidCanvas(result)

    val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        strokeWidth = 8f
        strokeCap = Paint.Cap.ROUND
    }
    val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(235, 255, 255, 255)
    }
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.BLACK
        textSize = 36f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    uiState.segments.forEach { seg ->
        canvas.drawLine(seg.start.x, seg.start.y, seg.end.x, seg.end.y, linePaint)
        canvas.drawCircle(seg.start.x, seg.start.y, 12f, linePaint)
        canvas.drawCircle(seg.end.x, seg.end.y, 12f, linePaint)

        val label = uiState.unit.formatLength(seg.lengthMeters)
        val w = textPaint.measureText(label) + 44f
        val rect = RectF(seg.midPoint.x - w / 2f, seg.midPoint.y - 26f, seg.midPoint.x + w / 2f, seg.midPoint.y + 26f)
        canvas.drawRoundRect(rect, 26f, 26f, pillPaint)
        canvas.drawText(label, seg.midPoint.x, seg.midPoint.y + 12f, textPaint)
    }

    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "Measure_${System.currentTimeMillis()}.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Measure")
        }
    }
    val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return
    context.contentResolver.openOutputStream(uri)?.use { out ->
        result.compress(Bitmap.CompressFormat.JPEG, 95, out)
    }
}
