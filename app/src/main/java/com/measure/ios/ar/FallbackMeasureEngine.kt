package com.measure.ios.ar

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.ui.geometry.Offset
import com.measure.ios.audio.TactileAudioEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tan

private data class Vec3(val x: Float, val y: Float, val z: Float)

private data class FallbackSegment(
    val id: Long,
    val start: Vec3,
    val end: Vec3,
    val showVernierRuler: Boolean = false
)

private data class FallbackPolygon(
    val id: Long,
    val vertices: List<Vec3>,
    val areaSqMeters: Float,
    val proportionGlyph: ProportionGlyph,
    val extrudedHeightMeters: Float? = null
)

/**
 * 3D IMU + Optical-Intrinsics Spatial Measurement Engine for devices without ARCore.
 * Projects true 3D anchors onto the live Camera2 feed with perspective reticle tilt,
 * magnetic snapping, 90°/10cm detents, polygon closure, and 3D volume extrusion.
 */
class FallbackMeasureEngine(
    context: Context,
    private val audioEngine: TactileAudioEngine
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        ?: sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)

    private val _uiState = MutableStateFlow(ArUiState())
    val uiState: StateFlow<ArUiState> = _uiState.asStateFlow()

    private val segments = CopyOnWriteArrayList<FallbackSegment>()
    private val polygons = CopyOnWriteArrayList<FallbackPolygon>()
    private val chainPoints = CopyOnWriteArrayList<Vec3>()
    private val historyRecords = CopyOnWriteArrayList<MeasurementRecord>()

    private var activeStart: Vec3? = null
    private var lastHitPoint: Vec3? = null
    private var snappedPoint: Vec3? = null

    private var isExtruding = false
    private var extrudeBasePolygonId: Long? = null
    private var currentExtrudeHeight = 0f

    private var wasSnapped = false
    private var wasRightAngle = false
    private var lastRoundDecimeter = -1

    private var nextId = 1L
    private var viewportW = 1080
    private var viewportH = 2400
    private var verticalFovRad = 1.12f // ~64 deg default, updated from real Camera2 intrinsics

    // Camera height above virtual horizontal surface (0.55m typical handheld desktop/object distance)
    private val cameraPos = Vec3(0f, 0f, 0.55f)
    private val rotationMatrix = FloatArray(9).apply {
        this[0] = 1f; this[4] = 1f; this[8] = 1f
    }

    private var smoothTiltX = 0f
    private var smoothTiltY = 0f

    fun start() {
        rotationSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
    }

    fun setViewport(width: Int, height: Int) {
        viewportW = width.coerceAtLeast(1)
        viewportH = height.coerceAtLeast(1)
    }

    fun setVerticalFov(fovRad: Float) {
        verticalFovRad = fovRad.coerceIn(0.6f, 1.6f)
    }

    fun cycleUnit() {
        val next = _uiState.value.unit.next()
        audioEngine.playSnapDetent(false)
        _uiState.value = _uiState.value.copy(unit = next)
    }

    fun toggleVernierOnSegment(segmentId: Long) {
        val idx = segments.indexOfFirst { it.id == segmentId }
        if (idx >= 0) {
            val seg = segments[idx]
            segments[idx] = seg.copy(showVernierRuler = !seg.showVernierRuler)
            audioEngine.playSnapDetent(false)
        }
    }

    fun addOrClosePoint() {
        if (isExtruding) {
            val polyId = extrudeBasePolygonId
            val idx = polygons.indexOfFirst { it.id == polyId }
            if (idx >= 0 && currentExtrudeHeight > 0.01f) {
                val poly = polygons[idx]
                polygons[idx] = poly.copy(extrudedHeightMeters = currentExtrudeHeight)
                val volLiters = poly.areaSqMeters * currentExtrudeHeight * 1000f
                historyRecords.add(
                    0,
                    MeasurementRecord(
                        id = nextId++,
                        label = String.format("%.1f L", volLiters),
                        rawMeters = currentExtrudeHeight,
                        isArea = true
                    )
                )
                audioEngine.playLoopClosed(true)
            }
            isExtruding = false
            extrudeBasePolygonId = null
            currentExtrudeHeight = 0f
            return
        }

        val target = snappedPoint ?: lastHitPoint ?: return
        val start = activeStart
        if (start == null) {
            activeStart = target
            chainPoints.clear()
            chainPoints.add(target)
            audioEngine.playAnchorDrop(0f)
        } else {
            val length = dist(start, target)
            if (length < 0.004f) return

            val segId = nextId++
            segments.add(FallbackSegment(id = segId, start = start, end = target))
            historyRecords.add(
                0,
                MeasurementRecord(
                    id = segId,
                    label = _uiState.value.unit.formatLength(length),
                    rawMeters = length,
                    isArea = false
                )
            )

            val first = chainPoints.firstOrNull()
            if (chainPoints.size >= 3 && first != null && dist(target, first) < 0.04f) {
                val area = computeArea(chainPoints)
                val prop = detectProportion(chainPoints)
                val polyId = nextId++
                polygons.add(
                    FallbackPolygon(
                        id = polyId,
                        vertices = chainPoints.toList(),
                        areaSqMeters = area,
                        proportionGlyph = prop
                    )
                )
                historyRecords.add(
                    0,
                    MeasurementRecord(
                        id = polyId,
                        label = _uiState.value.unit.formatArea(area),
                        rawMeters = area,
                        isArea = true
                    )
                )
                audioEngine.playLoopClosed(prop != ProportionGlyph.NONE)
                activeStart = null
                chainPoints.clear()
            } else {
                chainPoints.add(target)
                activeStart = target
                audioEngine.playAnchorDrop(length)
            }
        }
    }

    fun startExtrusionIfPossible() {
        val lastPoly = polygons.lastOrNull() ?: return
        if (activeStart != null) return
        isExtruding = true
        extrudeBasePolygonId = lastPoly.id
        currentExtrudeHeight = 0.08f
        audioEngine.playSnapDetent(true)
    }

    fun undo() {
        if (isExtruding) {
            isExtruding = false
            extrudeBasePolygonId = null
            currentExtrudeHeight = 0f
            audioEngine.playUndo()
            return
        }
        if (activeStart != null && chainPoints.size <= 1) {
            activeStart = null
            chainPoints.clear()
            audioEngine.playUndo()
            return
        }
        if (segments.isNotEmpty()) {
            val removed = segments.removeAt(segments.lastIndex)
            if (chainPoints.isNotEmpty()) {
                chainPoints.removeAt(chainPoints.lastIndex)
                activeStart = chainPoints.lastOrNull()
            } else {
                activeStart = null
            }
            historyRecords.removeAll { it.id == removed.id }
            audioEngine.playUndo()
        }
    }

    fun clearAll() {
        isExtruding = false
        extrudeBasePolygonId = null
        currentExtrudeHeight = 0f
        activeStart = null
        snappedPoint = null
        segments.clear()
        polygons.clear()
        chainPoints.clear()
        historyRecords.clear()
        audioEngine.playUndo()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ROTATION_VECTOR &&
            event.sensor.type != Sensor.TYPE_GAME_ROTATION_VECTOR
        ) return

        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
        updateSpatialFrame()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun updateSpatialFrame() {
        // Rear camera look direction in world coords = R * (0, 0, -1)
        val lookX = -rotationMatrix[2]
        val lookY = -rotationMatrix[5]
        val lookZ = -rotationMatrix[8]

        // Ray-plane intersection: horizontal plane z = 0 when pointing down, else virtual wall at 1.2m
        val hit: Vec3 = if (lookZ < -0.14f) {
            val t = (-cameraPos.z / lookZ).coerceIn(0.18f, 4.5f)
            Vec3(cameraPos.x + lookX * t, cameraPos.y + lookY * t, 0f)
        } else {
            val t = 1.2f
            Vec3(cameraPos.x + lookX * t, cameraPos.y + lookY * t, cameraPos.z + lookZ * t)
        }
        lastHitPoint = hit

        // Surface normal (0, 0, 1) transformed to device coords = R^T * (0, 0, 1) = (R[6], R[7], R[8])
        val nx = rotationMatrix[6]
        val ny = rotationMatrix[7]
        val nz = rotationMatrix[8]
        val targetTiltX = Math.toDegrees(atan2(ny.toDouble(), nz.toDouble())).toFloat().coerceIn(-68f, 68f)
        val targetTiltY = Math.toDegrees(atan2(-nx.toDouble(), nz.toDouble())).toFloat().coerceIn(-68f, 68f)
        smoothTiltX += (targetTiltX - smoothTiltX) * 0.25f
        smoothTiltY += (targetTiltY - smoothTiltY) * 0.25f

        val cx = viewportW * 0.5f
        val cy = viewportH * 0.5f

        // Magnetic snap to existing points
        var candidateSnap: Vec3? = null
        var bestDistPx = 56f
        val allPts = buildList {
            chainPoints.forEach { add(it) }
            segments.forEach {
                add(it.start)
                add(it.end)
            }
        }
        for (pt in allPts) {
            if (pt == activeStart) continue
            val sc = project(pt) ?: continue
            val d = hypot(sc.x - cx, sc.y - cy)
            if (d < bestDistPx) {
                bestDistPx = d
                candidateSnap = pt
            }
        }
        snappedPoint = candidateSnap
        val isSnapped = candidateSnap != null
        if (isSnapped && !wasSnapped) {
            audioEngine.playSnapDetent(false)
        }
        wasSnapped = isSnapped

        val startA = activeStart
        val endPt = candidateSnap ?: hit
        var previewLen: Float? = null
        var previewStart2D: Offset? = null
        var previewEnd2D: Offset? = null
        var rightAngleSnap = false
        var roundSnap = false

        if (startA != null && !isExtruding) {
            previewLen = dist(startA, endPt)
            previewStart2D = project(startA)
            previewEnd2D = project(endPt)

            rightAngleSnap = isRightAngle(startA, endPt)
            if (rightAngleSnap && !wasRightAngle) {
                audioEngine.playSnapDetent(true)
            }
            wasRightAngle = rightAngleSnap

            val cm = previewLen * 100f
            val nearestDeci = (cm / 10f).roundToInt() * 10
            if (nearestDeci >= 10 && abs(cm - nearestDeci) < 0.45f) {
                roundSnap = true
                if (lastRoundDecimeter != nearestDeci) {
                    lastRoundDecimeter = nearestDeci
                    audioEngine.playSnapDetent(false)
                }
            } else {
                lastRoundDecimeter = -1
            }
        } else {
            wasRightAngle = false
            lastRoundDecimeter = -1
        }

        // Vertical extrusion controlled by phone pitch upward
        if (isExtruding) {
            val poly = polygons.firstOrNull { it.id == extrudeBasePolygonId }
            if (poly != null && poly.vertices.isNotEmpty()) {
                val base = poly.vertices[0]
                val horizDist = hypot(base.x - cameraPos.x, base.y - cameraPos.y).coerceAtLeast(0.3f)
                val targetZ = cameraPos.z + lookZ * horizDist
                currentExtrudeHeight = targetZ.coerceIn(0.02f, 2.0f)
            }
        }

        val projSegments = segments.mapNotNull { seg ->
            val p1 = project(seg.start) ?: return@mapNotNull null
            val p2 = project(seg.end) ?: return@mapNotNull null
            ProjectedSegment(
                id = seg.id,
                start = p1,
                end = p2,
                midPoint = Offset((p1.x + p2.x) * 0.5f, (p1.y + p2.y) * 0.5f),
                lengthMeters = dist(seg.start, seg.end),
                isRightAngleAtStart = false,
                showVernierRuler = seg.showVernierRuler
            )
        }

        val projPolygons = polygons.mapNotNull { poly ->
            val pts = poly.vertices.mapNotNull { project(it) }
            if (pts.size < 3) return@mapNotNull null
            val cxPoly = pts.map { it.x }.average().toFloat()
            val cyPoly = pts.map { it.y }.average().toFloat()

            val h = if (isExtruding && poly.id == extrudeBasePolygonId) {
                currentExtrudeHeight
            } else {
                poly.extrudedHeightMeters
            }
            val topPts = if (h != null && h > 0.005f) {
                poly.vertices.mapNotNull { v -> project(Vec3(v.x, v.y, v.z + h)) }
            } else {
                emptyList()
            }

            ProjectedPolygon(
                id = poly.id,
                vertices = pts,
                centroid = Offset(cxPoly, cyPoly),
                areaSqMeters = poly.areaSqMeters,
                proportionGlyph = poly.proportionGlyph,
                extrudedTopVertices = topPts,
                volumeCubicMeters = if (h != null) poly.areaSqMeters * h else null
            )
        }

        _uiState.value = _uiState.value.copy(
            reticle = ReticleState(
                isTrackingPlane = true,
                isSnappedToPoint = isSnapped,
                isRightAngleSnap = rightAngleSnap,
                isRoundIntervalSnap = roundSnap,
                tiltXDeg = smoothTiltX,
                tiltYDeg = smoothTiltY,
                previewLengthMeters = previewLen,
                previewStartScreen = previewStart2D,
                previewEndScreen = previewEnd2D
            ),
            activePointScreen = activeStart?.let { project(it) },
            segments = projSegments,
            polygons = projPolygons,
            canUndo = segments.isNotEmpty() || activeStart != null || isExtruding,
            hasAnyMeasurement = segments.isNotEmpty() || polygons.isNotEmpty() || activeStart != null,
            canExtrudeActivePolygon = polygons.isNotEmpty() && activeStart == null && !isExtruding,
            isExtruding = isExtruding,
            history = historyRecords.toList()
        )
    }

    private fun project(worldPt: Vec3): Offset? {
        val wx = worldPt.x - cameraPos.x
        val wy = worldPt.y - cameraPos.y
        val wz = worldPt.z - cameraPos.z

        // Transform world delta into device coordinates: R^T * delta
        val dx = rotationMatrix[0] * wx + rotationMatrix[3] * wy + rotationMatrix[6] * wz
        val dy = rotationMatrix[1] * wx + rotationMatrix[4] * wy + rotationMatrix[7] * wz
        val dz = rotationMatrix[2] * wx + rotationMatrix[5] * wy + rotationMatrix[8] * wz

        val depth = -dz
        if (depth <= 0.04f) return null

        val focalPx = (viewportH * 0.5f) / tan((verticalFovRad * 0.5f).toDouble()).toFloat()
        val sx = viewportW * 0.5f + (dx / depth) * focalPx
        val sy = viewportH * 0.5f - (dy / depth) * focalPx
        return Offset(sx, sy)
    }

    private fun dist(a: Vec3, b: Vec3): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun isRightAngle(currStart: Vec3, currEnd: Vec3): Boolean {
        if (chainPoints.size < 2) return false
        val prev = chainPoints[chainPoints.size - 2]
        val v1x = currStart.x - prev.x
        val v1y = currStart.y - prev.y
        val v1z = currStart.z - prev.z
        val v2x = currEnd.x - currStart.x
        val v2y = currEnd.y - currStart.y
        val v2z = currEnd.z - currStart.z
        val m1 = sqrt(v1x * v1x + v1y * v1y + v1z * v1z)
        val m2 = sqrt(v2x * v2x + v2y * v2y + v2z * v2z)
        if (m1 < 0.02f || m2 < 0.02f) return false
        val dot = (v1x * v2x + v1y * v2y + v1z * v2z) / (m1 * m2)
        val deg = Math.toDegrees(acos(dot.coerceIn(-1f, 1f).toDouble())).toFloat()
        return abs(deg - 90f) < 2.8f
    }

    private fun computeArea(pts: List<Vec3>): Float {
        if (pts.size < 3) return 0f
        var sx = 0f
        var sy = 0f
        var sz = 0f
        for (i in pts.indices) {
            val a = pts[i]
            val b = pts[(i + 1) % pts.size]
            sx += a.y * b.z - a.z * b.y
            sy += a.z * b.x - a.x * b.z
            sz += a.x * b.y - a.y * b.x
        }
        return 0.5f * sqrt(sx * sx + sy * sy + sz * sz)
    }

    private fun detectProportion(pts: List<Vec3>): ProportionGlyph {
        if (pts.size != 4) return ProportionGlyph.NONE
        val d0 = dist(pts[0], pts[1])
        val d1 = dist(pts[1], pts[2])
        if (d0 < 0.02f || d1 < 0.02f) return ProportionGlyph.NONE
        val ratio = if (d0 > d1) d0 / d1 else d1 / d0
        return when {
            ratio in 0.96f..1.04f -> ProportionGlyph.SQUARE
            ratio in 1.57f..1.66f -> ProportionGlyph.GOLDEN_RATIO
            else -> ProportionGlyph.NONE
        }
    }
}
