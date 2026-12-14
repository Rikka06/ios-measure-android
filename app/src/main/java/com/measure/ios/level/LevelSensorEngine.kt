package com.measure.ios.level

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

data class LevelState(
    val isFlatMode: Boolean = true,
    val displayAngleDeg: Float = 0f,
    val offsetXNorm: Float = 0f,
    val offsetYNorm: Float = 0f,
    val horizonTiltDeg: Float = 0f,
    val isZeroLocked: Boolean = false,
    val hasRelativeZero: Boolean = false,
    val seismographRing: List<Float> = emptyList(),
    val showSeismograph: Boolean = false
)

class LevelSensorEngine(
    context: Context,
    private val onZeroLocked: () -> Unit
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)

    private val _state = MutableStateFlow(LevelState())
    val state: StateFlow<LevelState> = _state.asStateFlow()

    private val rotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    private var smoothPitch = 0f
    private var smoothRoll = 0f
    private var refPitch = 0f
    private var refRoll = 0f
    private var hasRelativeZero = false
    private var isFlat = true
    private var wasLocked = false
    private var showSeismograph = false

    private val tremorRing = ArrayDeque<Float>(72)

    fun start() {
        rotationSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        accelSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
    }

    fun toggleRelativeZero() {
        if (hasRelativeZero) {
            hasRelativeZero = false
            refPitch = 0f
            refRoll = 0f
        } else {
            hasRelativeZero = true
            refPitch = smoothPitch
            refRoll = smoothRoll
        }
        wasLocked = false
        updateState()
    }

    fun toggleSeismograph() {
        showSeismograph = !showSeismograph
        if (!showSeismograph) tremorRing.clear()
        updateState()
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                // Gravity vector in device coordinates is the 3rd row of rotationMatrix: (rm[6], rm[7], rm[8])
                val gx = rotationMatrix[6]
                val gy = rotationMatrix[7]
                val gz = rotationMatrix[8]

                val rawPitch = Math.toDegrees(atan2(gy.toDouble(), sqrt((gx * gx + gz * gz).toDouble()))).toFloat()
                val rawRoll = Math.toDegrees(atan2(-gx.toDouble(), gz.toDouble())).toFloat()

                val alpha = 0.18f
                smoothPitch += (rawPitch - smoothPitch) * alpha
                smoothRoll += (rawRoll - smoothRoll) * alpha

                // Hysteresis between flat table mode and upright edge mode
                val totalTiltFromFlat = hypot(smoothPitch, abs(smoothRoll).coerceAtMost(90f))
                if (isFlat && totalTiltFromFlat > 42f) {
                    isFlat = false
                } else if (!isFlat && totalTiltFromFlat < 34f) {
                    isFlat = true
                }

                updateState(gx, gy, gz)
            }

            Sensor.TYPE_LINEAR_ACCELERATION -> {
                if (!showSeismograph) return
                val mag = sqrt(
                    event.values[0] * event.values[0] +
                        event.values[1] * event.values[1] +
                        event.values[2] * event.values[2]
                )
                if (tremorRing.size >= 72) tremorRing.removeFirst()
                tremorRing.addLast((mag / 1.5f).coerceIn(0f, 1f))
            }
        }
    }

    private fun updateState(gx: Float = 0f, gy: Float = 0f, gz: Float = 1f) {
        val adjPitch = smoothPitch - refPitch
        val adjRoll = smoothRoll - refRoll

        val displayAngle: Float
        val offX: Float
        val offY: Float
        val horizonTilt: Float

        if (isFlat) {
            displayAngle = hypot(adjPitch, adjRoll)
            offX = (adjRoll / 45f).coerceIn(-1f, 1f)
            offY = (adjPitch / 45f).coerceIn(-1f, 1f)
            horizonTilt = 0f
        } else {
            // Upright / portrait or landscape edge inclinometer
            SensorManager.getOrientation(rotationMatrix, orientationAngles)
            val uprightRoll = Math.toDegrees(atan2(gx.toDouble(), gy.toDouble())).toFloat()
            val nearestAxis = when {
                abs(uprightRoll) < 45f -> 0f
                uprightRoll > 45f && uprightRoll < 135f -> 90f
                uprightRoll < -45f && uprightRoll > -135f -> -90f
                else -> 180f
            }
            var delta = uprightRoll - nearestAxis
            if (delta > 180f) delta -= 360f
            if (delta < -180f) delta += 360f
            if (hasRelativeZero) {
                delta -= refRoll
            }
            displayAngle = delta
            horizonTilt = delta
            offX = 0f
            offY = 0f
        }

        val locked = abs(displayAngle) < 0.45f
        if (locked && !wasLocked) {
            onZeroLocked()
        }
        wasLocked = locked

        _state.value = LevelState(
            isFlatMode = isFlat,
            displayAngleDeg = displayAngle,
            offsetXNorm = offX,
            offsetYNorm = offY,
            horizonTiltDeg = horizonTilt,
            isZeroLocked = locked,
            hasRelativeZero = hasRelativeZero,
            seismographRing = if (showSeismograph) tremorRing.toList() else emptyList(),
            showSeismograph = showSeismograph
        )
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
