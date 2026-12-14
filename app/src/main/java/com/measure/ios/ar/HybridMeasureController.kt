package com.measure.ios.ar

import android.content.Context
import com.measure.ios.audio.TactileAudioEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class CameraBackend {
    ARCORE,
    CAMERA2_IMU
}

/**
 * Orchestrates ARCore as primary engine and automatically falls back to
 * Camera2 + IMU spatial engine whenever ARCore is unavailable or fails to deliver frames.
 */
class HybridMeasureController(
    context: Context,
    audioEngine: TactileAudioEngine
) {
    val arController = ArMeasureController(context, audioEngine)
    val fallbackEngine = FallbackMeasureEngine(context, audioEngine)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _backend = MutableStateFlow(
        if (arController.isArCoreReady()) CameraBackend.ARCORE else CameraBackend.CAMERA2_IMU
    )
    val backend: StateFlow<CameraBackend> = _backend.asStateFlow()

    private val _uiState = MutableStateFlow(ArUiState())
    val uiState: StateFlow<ArUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            arController.uiState.collect { st ->
                if (_backend.value == CameraBackend.ARCORE) {
                    _uiState.value = st
                }
            }
        }
        scope.launch {
            fallbackEngine.uiState.collect { st ->
                if (_backend.value == CameraBackend.CAMERA2_IMU) {
                    _uiState.value = st
                }
            }
        }
    }

    fun onResume() {
        if (_backend.value == CameraBackend.ARCORE) {
            val ok = arController.resumeSession()
            if (!ok) {
                switchToFallback()
            } else {
                // Watchdog: if ARCore produces no live frame within 2.5s, fall back cleanly
                scope.launch {
                    delay(2500L)
                    if (_backend.value == CameraBackend.ARCORE && !arController.hasRenderedFrame) {
                        switchToFallback()
                    }
                }
            }
        } else {
            fallbackEngine.start()
        }
    }

    fun onPause() {
        arController.pauseSession()
        fallbackEngine.stop()
    }

    fun onDestroy() {
        arController.closeSession()
        fallbackEngine.stop()
        scope.cancel()
    }

    private fun switchToFallback() {
        arController.closeSession()
        _backend.value = CameraBackend.CAMERA2_IMU
        fallbackEngine.start()
    }

    fun setViewport(width: Int, height: Int) {
        arController.setViewport(width, height)
        fallbackEngine.setViewport(width, height)
    }

    fun setCameraVerticalFov(fovRad: Float) {
        fallbackEngine.setVerticalFov(fovRad)
    }

    fun cycleUnit() {
        if (_backend.value == CameraBackend.ARCORE) arController.cycleUnit() else fallbackEngine.cycleUnit()
    }

    fun toggleVernierOnSegment(id: Long) {
        if (_backend.value == CameraBackend.ARCORE) {
            arController.toggleVernierOnSegment(id)
        } else {
            fallbackEngine.toggleVernierOnSegment(id)
        }
    }

    fun addOrClosePoint() {
        if (_backend.value == CameraBackend.ARCORE) arController.addOrClosePoint() else fallbackEngine.addOrClosePoint()
    }

    fun startExtrusionIfPossible() {
        if (_backend.value == CameraBackend.ARCORE) {
            arController.startExtrusionIfPossible()
        } else {
            fallbackEngine.startExtrusionIfPossible()
        }
    }

    fun undo() {
        if (_backend.value == CameraBackend.ARCORE) arController.undo() else fallbackEngine.undo()
    }

    fun clearAll() {
        if (_backend.value == CameraBackend.ARCORE) arController.clearAll() else fallbackEngine.clearAll()
    }
}
