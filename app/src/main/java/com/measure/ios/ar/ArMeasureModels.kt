package com.measure.ios.ar

import androidx.compose.ui.geometry.Offset
import com.google.ar.core.Anchor

enum class MeasureUnit {
    CM, MM, M, INCH;

    fun next(): MeasureUnit = when (this) {
        CM -> MM
        MM -> M
        M -> INCH
        INCH -> CM
    }

    fun formatLength(meters: Float): String = when (this) {
        CM -> String.format("%.1f cm", meters * 100f)
        MM -> String.format("%.0f mm", meters * 1000f)
        M -> String.format("%.2f m", meters)
        INCH -> {
            val totalInches = meters * 39.3701f
            if (totalInches >= 12f) {
                val ft = (totalInches / 12f).toInt()
                val rem = totalInches - ft * 12f
                String.format("%d' %.1f\"", ft, rem)
            } else {
                String.format("%.1f in", totalInches)
            }
        }
    }

    fun formatArea(sqMeters: Float): String = when (this) {
        INCH -> String.format("%.1f sq ft", sqMeters * 10.7639f)
        else -> String.format("%.2f m²", sqMeters)
    }
}

enum class ProportionGlyph {
    NONE, SQUARE, GOLDEN_RATIO
}

data class MeasureSegment3D(
    val id: Long,
    val startAnchor: Anchor,
    val endAnchor: Anchor,
    val showVernierRuler: Boolean = false
)

data class ClosedPolygon3D(
    val id: Long,
    val anchors: List<Anchor>,
    val areaSqMeters: Float,
    val proportionGlyph: ProportionGlyph,
    val extrudedHeightMeters: Float? = null
)

data class ProjectedPoint(
    val screenPos: Offset,
    val isVisible: Boolean
)

data class ProjectedSegment(
    val id: Long,
    val start: Offset,
    val end: Offset,
    val midPoint: Offset,
    val lengthMeters: Float,
    val isRightAngleAtStart: Boolean,
    val showVernierRuler: Boolean
)

data class ProjectedPolygon(
    val id: Long,
    val vertices: List<Offset>,
    val centroid: Offset,
    val areaSqMeters: Float,
    val proportionGlyph: ProportionGlyph,
    val extrudedTopVertices: List<Offset> = emptyList(),
    val volumeCubicMeters: Float? = null
)

data class ReticleState(
    val isTrackingPlane: Boolean = false,
    val isSnappedToPoint: Boolean = false,
    val isRightAngleSnap: Boolean = false,
    val isRoundIntervalSnap: Boolean = false,
    val tiltXDeg: Float = 0f,
    val tiltYDeg: Float = 0f,
    val rotationDeg: Float = 0f,
    val previewLengthMeters: Float? = null,
    val previewStartScreen: Offset? = null,
    val previewEndScreen: Offset? = null
)

data class MeasurementRecord(
    val id: Long,
    val label: String,
    val rawMeters: Float,
    val isArea: Boolean = false
)

data class ArUiState(
    val reticle: ReticleState = ReticleState(),
    val activePointScreen: Offset? = null,
    val segments: List<ProjectedSegment> = emptyList(),
    val polygons: List<ProjectedPolygon> = emptyList(),
    val unit: MeasureUnit = MeasureUnit.CM,
    val canUndo: Boolean = false,
    val hasAnyMeasurement: Boolean = false,
    val canExtrudeActivePolygon: Boolean = false,
    val isExtruding: Boolean = false,
    val history: List<MeasurementRecord> = emptyList()
)
