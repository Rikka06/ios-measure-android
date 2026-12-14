package com.measure.ios.ar

import android.content.Context
import android.opengl.Matrix
import androidx.compose.ui.geometry.Offset
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.measure.ios.audio.TactileAudioEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

class ArMeasureController(
    private val context: Context,
    private val audioEngine: TactileAudioEngine
) {
    val sessionLock = Any()

    @Volatile
    var session: Session? = null
        private set

    @Volatile
    var hasRenderedFrame: Boolean = false
        private set

    private val _uiState = MutableStateFlow(ArUiState())
    val uiState: StateFlow<ArUiState> = _uiState.asStateFlow()

    private val segments = CopyOnWriteArrayList<MeasureSegment3D>()
    private val polygons = CopyOnWriteArrayList<ClosedPolygon3D>()
    private val chainAnchors = CopyOnWriteArrayList<Anchor>()
    private val historyRecords = CopyOnWriteArrayList<MeasurementRecord>()

    private var activeStartAnchor: Anchor? = null
    private var lastHitPose: Pose? = null
    private var snappedTargetAnchor: Anchor? = null
    private var isExtruding = false
    private var extrudeBasePolygonId: Long? = null
    private var currentExtrudeHeight = 0f

    private var wasSnappedPoint = false
    private var wasRightAngle = false
    private var lastRoundDecimeter = -1

    private var nextId = 1L
    private var viewportWidth = 1080
    private var viewportHeight = 2400

    private val viewMatrix = FloatArray(16)
    private val projMatrix = FloatArray(16)
    private val viewProjMatrix = FloatArray(16)

    private var smoothTiltX = 0f
    private var smoothTiltY = 0f

    fun isArCoreReady(): Boolean {
        return try {
            val availability = ArCoreApk.getInstance().checkAvailability(context)
            availability == ArCoreApk.Availability.SUPPORTED_INSTALLED
        } catch (_: Throwable) {
            false
        }
    }

    fun resumeSession(): Boolean {
        synchronized(sessionLock) {
            return try {
                if (!isArCoreReady()) return false
                if (session == null) {
                    val s = Session(context)
                    val config = Config(s).apply {
                        planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                        depthMode = if (s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) {
                            Config.DepthMode.AUTOMATIC
                        } else {
                            Config.DepthMode.DISABLED
                        }
                        focusMode = Config.FocusMode.AUTO
                        updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                    }
                    s.configure(config)
                    session = s
                }
                session?.resume()
                true
            } catch (_: Throwable) {
                runCatching { session?.close() }
                session = null
                false
            }
        }
    }

    fun pauseSession() {
        synchronized(sessionLock) {
            runCatching { session?.pause() }
        }
    }

    fun closeSession() {
        synchronized(sessionLock) {
            clearAll()
            runCatching { session?.close() }
            session = null
            hasRenderedFrame = false
        }
    }

    fun setViewport(width: Int, height: Int) {
        viewportWidth = width.coerceAtLeast(1)
        viewportHeight = height.coerceAtLeast(1)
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
        synchronized(sessionLock) {
            val s = session ?: return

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

            val targetPose = snappedTargetAnchor?.pose ?: lastHitPose ?: return
            val newAnchor = snappedTargetAnchor ?: runCatching { s.createAnchor(targetPose) }.getOrNull() ?: return

            val currentStart = activeStartAnchor
            if (currentStart == null) {
                activeStartAnchor = newAnchor
                chainAnchors.clear()
                chainAnchors.add(newAnchor)
                audioEngine.playAnchorDrop(0f)
            } else {
                val length = distance3D(currentStart.pose, newAnchor.pose)
                if (length < 0.005f) return

                val segId = nextId++
                segments.add(
                    MeasureSegment3D(
                        id = segId,
                        startAnchor = currentStart,
                        endAnchor = newAnchor
                    )
                )
                historyRecords.add(
                    0,
                    MeasurementRecord(
                        id = segId,
                        label = _uiState.value.unit.formatLength(length),
                        rawMeters = length,
                        isArea = false
                    )
                )

                val firstInChain = chainAnchors.firstOrNull()
                if (chainAnchors.size >= 3 && firstInChain != null &&
                    distance3D(newAnchor.pose, firstInChain.pose) < 0.04f
                ) {
                    val area = computePolygonArea3D(chainAnchors.map { it.pose })
                    val prop = detectProportion(chainAnchors.map { it.pose })
                    val polyId = nextId++
                    polygons.add(
                        ClosedPolygon3D(
                            id = polyId,
                            anchors = chainAnchors.toList(),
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
                    activeStartAnchor = null
                    chainAnchors.clear()
                } else {
                    chainAnchors.add(newAnchor)
                    activeStartAnchor = newAnchor
                    audioEngine.playAnchorDrop(length)
                }
            }
        }
    }

    fun startExtrusionIfPossible() {
        val lastPoly = polygons.lastOrNull() ?: return
        if (activeStartAnchor != null) return
        isExtruding = true
        extrudeBasePolygonId = lastPoly.id
        currentExtrudeHeight = 0.10f
        audioEngine.playSnapDetent(true)
    }

    fun undo() {
        synchronized(sessionLock) {
            if (isExtruding) {
                isExtruding = false
                extrudeBasePolygonId = null
                currentExtrudeHeight = 0f
                audioEngine.playUndo()
                return
            }
            if (activeStartAnchor != null && chainAnchors.size <= 1) {
                runCatching { activeStartAnchor?.detach() }
                activeStartAnchor = null
                chainAnchors.clear()
                audioEngine.playUndo()
                return
            }
            if (segments.isNotEmpty()) {
                val removed = segments.removeAt(segments.lastIndex)
                if (chainAnchors.isNotEmpty()) {
                    chainAnchors.removeAt(chainAnchors.lastIndex)
                    activeStartAnchor = chainAnchors.lastOrNull()
                } else {
                    activeStartAnchor = null
                }
                historyRecords.removeAll { it.id == removed.id }
                audioEngine.playUndo()
            }
        }
    }

    fun clearAll() {
        synchronized(sessionLock) {
            isExtruding = false
            extrudeBasePolygonId = null
            currentExtrudeHeight = 0f
            activeStartAnchor = null
            snappedTargetAnchor = null
            segments.forEach {
                runCatching { it.startAnchor.detach() }
                runCatching { it.endAnchor.detach() }
            }
            segments.clear()
            polygons.clear()
            chainAnchors.clear()
            historyRecords.clear()
            audioEngine.playUndo()
        }
    }

    fun onFrameUpdate(frame: Frame) {
        if (frame.timestamp != 0L) {
            hasRenderedFrame = true
        }
        val camera = frame.camera
        if (camera.trackingState != TrackingState.TRACKING) {
            _uiState.value = _uiState.value.copy(
                reticle = ReticleState(isTrackingPlane = false)
            )
            return
        }

        camera.getViewMatrix(viewMatrix, 0)
        camera.getProjectionMatrix(projMatrix, 0, 0.05f, 50f)
        Matrix.multiplyMM(viewProjMatrix, 0, projMatrix, 0, viewMatrix, 0)

        val cx = viewportWidth * 0.5f
        val cy = viewportHeight * 0.5f

        val hitResults = frame.hitTest(cx, cy)
        val bestHit: HitResult? = hitResults.firstOrNull { hit ->
            val trackable = hit.trackable
            (trackable is Plane && trackable.isPoseInPolygon(hit.hitPose) &&
                trackable.trackingState == TrackingState.TRACKING) ||
                (trackable is Point && trackable.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL)
        }

        lastHitPose = bestHit?.hitPose

        var targetTiltX = 0f
        var targetTiltY = 0f
        if (bestHit != null) {
            val yAxis = bestHit.hitPose.yAxis
            val camNormal = FloatArray(4)
            Matrix.multiplyMV(camNormal, 0, viewMatrix, 0, floatArrayOf(yAxis[0], yAxis[1], yAxis[2], 0f), 0)
            targetTiltX = Math.toDegrees(atan2(camNormal[1].toDouble(), camNormal[2].toDouble())).toFloat()
                .coerceIn(-68f, 68f)
            targetTiltY = Math.toDegrees(atan2(-camNormal[0].toDouble(), camNormal[2].toDouble())).toFloat()
                .coerceIn(-68f, 68f)
        }
        smoothTiltX += (targetTiltX - smoothTiltX) * 0.25f
        smoothTiltY += (targetTiltY - smoothTiltY) * 0.25f

        var candidateSnap: Anchor? = null
        var bestDistPx = 56f
        val allAnchors = buildList {
            chainAnchors.forEach { add(it) }
            segments.forEach {
                add(it.startAnchor)
                add(it.endAnchor)
            }
        }.distinct()

        for (anchor in allAnchors) {
            if (anchor == activeStartAnchor) continue
            val screen = projectPose(anchor.pose) ?: continue
            val d = kotlin.math.hypot(screen.x - cx, screen.y - cy)
            if (d < bestDistPx) {
                bestDistPx = d
                candidateSnap = anchor
            }
        }
        snappedTargetAnchor = candidateSnap
        val isSnapped = candidateSnap != null
        if (isSnapped && !wasSnappedPoint) {
            audioEngine.playSnapDetent(false)
        }
        wasSnappedPoint = isSnapped

        val startA = activeStartAnchor
        val endPose = candidateSnap?.pose ?: bestHit?.hitPose
        var previewLen: Float? = null
        var previewStart2D: Offset? = null
        var previewEnd2D: Offset? = null
        var rightAngleSnap = false
        var roundSnap = false

        if (startA != null && endPose != null && !isExtruding) {
            previewLen = distance3D(startA.pose, endPose)
            previewStart2D = projectPose(startA.pose)
            previewEnd2D = projectPose(endPose)

            rightAngleSnap = isRightAngleWithPrevious(startA.pose, endPose)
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

        if (isExtruding) {
            val poly = polygons.firstOrNull { it.id == extrudeBasePolygonId }
            if (poly != null && poly.anchors.isNotEmpty()) {
                val baseY = poly.anchors.map { it.pose.ty() }.average().toFloat()
                val camPose = camera.pose
                val forward = camPose.zAxis
                val pitch = -forward[1]
                val horizDist = kotlin.math.hypot(
                    camPose.tx() - poly.anchors[0].pose.tx(),
                    camPose.tz() - poly.anchors[0].pose.tz()
                ).coerceAtLeast(0.3f)
                val targetY = camPose.ty() + pitch * horizDist
                currentExtrudeHeight = (targetY - baseY).coerceIn(0.02f, 3.0f)
            }
        }

        val projSegments = segments.mapNotNull { seg ->
            val p1 = projectPose(seg.startAnchor.pose) ?: return@mapNotNull null
            val p2 = projectPose(seg.endAnchor.pose) ?: return@mapNotNull null
            ProjectedSegment(
                id = seg.id,
                start = p1,
                end = p2,
                midPoint = Offset((p1.x + p2.x) * 0.5f, (p1.y + p2.y) * 0.5f),
                lengthMeters = distance3D(seg.startAnchor.pose, seg.endAnchor.pose),
                isRightAngleAtStart = false,
                showVernierRuler = seg.showVernierRuler
            )
        }

        val projPolygons = polygons.mapNotNull { poly ->
            val pts = poly.anchors.mapNotNull { projectPose(it.pose) }
            if (pts.size < 3) return@mapNotNull null
            val cxPoly = pts.map { it.x }.average().toFloat()
            val cyPoly = pts.map { it.y }.average().toFloat()

            val h = if (isExtruding && poly.id == extrudeBasePolygonId) {
                currentExtrudeHeight
            } else {
                poly.extrudedHeightMeters
            }

            val topPts = if (h != null && h > 0.005f) {
                poly.anchors.mapNotNull { a ->
                    val p = a.pose
                    projectPose(Pose.makeTranslation(p.tx(), p.ty() + h, p.tz()))
                }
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
                isTrackingPlane = bestHit != null,
                isSnappedToPoint = isSnapped,
                isRightAngleSnap = rightAngleSnap,
                isRoundIntervalSnap = roundSnap,
                tiltXDeg = smoothTiltX,
                tiltYDeg = smoothTiltY,
                previewLengthMeters = previewLen,
                previewStartScreen = previewStart2D,
                previewEndScreen = previewEnd2D
            ),
            activePointScreen = startA?.let { projectPose(it.pose) },
            segments = projSegments,
            polygons = projPolygons,
            canUndo = segments.isNotEmpty() || activeStartAnchor != null || isExtruding,
            hasAnyMeasurement = segments.isNotEmpty() || polygons.isNotEmpty() || activeStartAnchor != null,
            canExtrudeActivePolygon = polygons.isNotEmpty() && activeStartAnchor == null && !isExtruding,
            isExtruding = isExtruding,
            history = historyRecords.toList()
        )
    }

    private fun projectPose(pose: Pose): Offset? {
        val world = floatArrayOf(pose.tx(), pose.ty(), pose.tz(), 1f)
        val clip = FloatArray(4)
        Matrix.multiplyMV(clip, 0, viewProjMatrix, 0, world, 0)
        if (clip[3] <= 0.02f) return null
        val ndcX = clip[0] / clip[3]
        val ndcY = clip[1] / clip[3]
        val sx = (ndcX * 0.5f + 0.5f) * viewportWidth
        val sy = (1f - (ndcY * 0.5f + 0.5f)) * viewportHeight
        return Offset(sx, sy)
    }

    private fun distance3D(a: Pose, b: Pose): Float {
        val dx = a.tx() - b.tx()
        val dy = a.ty() - b.ty()
        val dz = a.tz() - b.tz()
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun isRightAngleWithPrevious(currStart: Pose, currEnd: Pose): Boolean {
        if (chainAnchors.size < 2) return false
        val prev = chainAnchors[chainAnchors.size - 2].pose
        val v1x = currStart.tx() - prev.tx()
        val v1y = currStart.ty() - prev.ty()
        val v1z = currStart.tz() - prev.tz()

        val v2x = currEnd.tx() - currStart.tx()
        val v2y = currEnd.ty() - currStart.ty()
        val v2z = currEnd.tz() - currStart.tz()

        val m1 = sqrt(v1x * v1x + v1y * v1y + v1z * v1z)
        val m2 = sqrt(v2x * v2x + v2y * v2y + v2z * v2z)
        if (m1 < 0.02f || m2 < 0.02f) return false

        val dot = (v1x * v2x + v1y * v2y + v1z * v2z) / (m1 * m2)
        val deg = Math.toDegrees(acos(dot.coerceIn(-1f, 1f).toDouble())).toFloat()
        return abs(deg - 90f) < 2.8f
    }

    private fun computePolygonArea3D(poses: List<Pose>): Float {
        if (poses.size < 3) return 0f
        var sx = 0f
        var sy = 0f
        var sz = 0f
        for (i in poses.indices) {
            val a = poses[i]
            val b = poses[(i + 1) % poses.size]
            sx += a.ty() * b.tz() - a.tz() * b.ty()
            sy += a.tz() * b.tx() - a.tx() * b.tz()
            sz += a.tx() * b.ty() - a.ty() * b.tx()
        }
        return 0.5f * sqrt(sx * sx + sy * sy + sz * sz)
    }

    private fun detectProportion(poses: List<Pose>): ProportionGlyph {
        if (poses.size != 4) return ProportionGlyph.NONE
        val d0 = distance3D(poses[0], poses[1])
        val d1 = distance3D(poses[1], poses[2])
        if (d0 < 0.02f || d1 < 0.02f) return ProportionGlyph.NONE
        val ratio = if (d0 > d1) d0 / d1 else d1 / d0
        return when {
            ratio in 0.96f..1.04f -> ProportionGlyph.SQUARE
            ratio in 1.57f..1.66f -> ProportionGlyph.GOLDEN_RATIO
            else -> ProportionGlyph.NONE
        }
    }
}
