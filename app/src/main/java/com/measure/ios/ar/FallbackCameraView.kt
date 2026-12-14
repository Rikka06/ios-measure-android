package com.measure.ios.ar

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.TextureView
import kotlin.math.abs
import kotlin.math.atan

/**
 * Universal Camera2 TextureView preview that works on every Android device
 * (including phones without Google Play Services for AR / ARCore).
 */
class FallbackCameraView(
    context: Context,
    private val onIntrinsicsReady: (verticalFovRad: Float) -> Unit
) : TextureView(context) {

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewSize: Size = Size(1920, 1080)
    private var sensorOrientation: Int = 90
    private var isStarted = false

    init {
        surfaceTextureListener = object : SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                if (isStarted) {
                    openCamera(width, height)
                }
            }

            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                configureTransform(width, height)
            }

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                closeCamera()
                return true
            }

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
        }
    }

    fun startPreview() {
        isStarted = true
        startBgThread()
        if (isAvailable && cameraDevice == null) {
            openCamera(width, height)
        }
    }

    fun stopPreview() {
        isStarted = false
        closeCamera()
        stopBgThread()
    }

    fun captureFrame(onCaptured: (Bitmap) -> Unit) {
        val bmp = bitmap ?: return
        onCaptured(bmp)
    }

    private fun startBgThread() {
        if (bgThread != null) return
        bgThread = HandlerThread("Camera2Preview").also {
            it.start()
            bgHandler = Handler(it.looper)
        }
    }

    private fun stopBgThread() {
        bgThread?.quitSafely()
        runCatching { bgThread?.join(500) }
        bgThread = null
        bgHandler = null
    }

    @SuppressLint("MissingPermission")
    private fun openCamera(viewWidth: Int, viewHeight: Int) {
        if (cameraDevice != null) return
        try {
            val cameraId = selectBackCameraId() ?: return
            val chars = cameraManager.getCameraCharacteristics(cameraId)
            sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90

            // Compute optical vertical FOV in portrait mode from real sensor intrinsics
            val focalLengths = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            val sensorSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            if (focalLengths != null && focalLengths.isNotEmpty() && sensorSize != null && focalLengths[0] > 0f) {
                // In portrait mode, the long side of the sensor aligns with screen height
                val longSide = maxOf(sensorSize.width, sensorSize.height)
                val vFov = (2.0 * atan((longSide / (2.0 * focalLengths[0])).toDouble())).toFloat()
                onIntrinsicsReady(vFov.coerceIn(0.65f, 1.55f))
            }

            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val sizes = map?.getOutputSizes(SurfaceTexture::class.java)
            if (!sizes.isNullOrEmpty()) {
                previewSize = chooseBestPreviewSize(sizes, viewWidth, viewHeight)
            }

            post { configureTransform(viewWidth, viewHeight) }

            cameraManager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (!isStarted) {
                            camera.close()
                            return
                        }
                        cameraDevice = camera
                        createPreviewSession(camera)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        if (cameraDevice === camera) cameraDevice = null
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        if (cameraDevice === camera) cameraDevice = null
                    }
                },
                bgHandler
            )
        } catch (_: Throwable) {
            // Gracefully ignore camera open failures
        }
    }

    private fun createPreviewSession(camera: CameraDevice) {
        val texture = surfaceTexture ?: return
        texture.setDefaultBufferSize(previewSize.width, previewSize.height)
        val surface = Surface(texture)

        val requestBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(surface)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        }

        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (cameraDevice == null) return
                captureSession = session
                runCatching {
                    session.setRepeatingRequest(requestBuilder.build(), null, bgHandler)
                }
            }

            override fun onConfigureFailed(session: CameraCaptureSession) = Unit
        }

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val config = SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    listOf(OutputConfiguration(surface)),
                    context.mainExecutor,
                    callback
                )
                camera.createCaptureSession(config)
            } else {
                @Suppress("DEPRECATION")
                camera.createCaptureSession(listOf(surface), callback, bgHandler)
            }
        }
    }

    private fun closeCamera() {
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
    }

    private fun selectBackCameraId(): String? {
        for (id in cameraManager.cameraIdList) {
            val chars = cameraManager.getCameraCharacteristics(id)
            if (chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) {
                return id
            }
        }
        return cameraManager.cameraIdList.firstOrNull()
    }

    private fun chooseBestPreviewSize(sizes: Array<Size>, viewW: Int, viewH: Int): Size {
        val targetAspect = if (viewW > 0 && viewH > 0) {
            maxOf(viewW, viewH).toFloat() / minOf(viewW, viewH).toFloat()
        } else {
            16f / 9f
        }
        return sizes
            .filter { it.width <= 1920 && it.height <= 1920 && it.width >= 640 }
            .minByOrNull { s ->
                val aspect = maxOf(s.width, s.height).toFloat() / minOf(s.width, s.height).toFloat()
                abs(aspect - targetAspect) * 10f - (s.width * s.height) / 5_000_000f
            } ?: sizes.first()
    }

    private fun configureTransform(viewWidth: Int, viewHeight: Int) {
        if (viewWidth <= 0 || viewHeight <= 0) return
        val isPortraitSensor = sensorOrientation == 90 || sensorOrientation == 270
        val bufW = if (isPortraitSensor) previewSize.height.toFloat() else previewSize.width.toFloat()
        val bufH = if (isPortraitSensor) previewSize.width.toFloat() else previewSize.height.toFloat()

        val viewAspect = viewWidth.toFloat() / viewHeight.toFloat()
        val bufAspect = bufW / bufH

        val scaleX: Float
        val scaleY: Float
        if (bufAspect > viewAspect) {
            scaleX = bufAspect / viewAspect
            scaleY = 1f
        } else {
            scaleX = 1f
            scaleY = viewAspect / bufAspect
        }

        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, viewWidth * 0.5f, viewHeight * 0.5f)
        setTransform(matrix)
    }
}
