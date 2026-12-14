package com.measure.ios.ar

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.Build
import android.view.Surface
import android.view.WindowManager
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Session
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class ArSurfaceView(
    context: Context,
    private val controller: ArMeasureController
) : GLSurfaceView(context) {

    private val renderer = ArCameraRenderer(context, controller)

    init {
        preserveEGLContextOnPause = true
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun captureCameraFrame(onCaptured: (Bitmap) -> Unit) {
        renderer.pendingCaptureCallback = onCaptured
    }
}

private class ArCameraRenderer(
    private val context: Context,
    private val controller: ArMeasureController
) : GLSurfaceView.Renderer {

    private var cameraTextureId = -1
    private var shaderProgram = 0
    private var positionAttrib = 0
    private var texCoordAttrib = 0
    private var textureUniform = 0

    private var viewportW = 1080
    private var viewportH = 2400
    private var displayRotation = Surface.ROTATION_0
    private var boundSession: Session? = null
    private var hasValidTexCoords = false

    @Volatile
    var pendingCaptureCallback: ((Bitmap) -> Unit)? = null

    private val quadVertices: FloatBuffer = ByteBuffer.allocateDirect(4 * 2 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .put(floatArrayOf(-1f, -1f, -1f, 1f, 1f, -1f, 1f, 1f))
        .apply { position(0) }

    private val transformedTexCoords: FloatBuffer = ByteBuffer.allocateDirect(4 * 2 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)

        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        cameraTextureId = textures[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTextureId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)

        val vs = compileShader(
            GLES20.GL_VERTEX_SHADER,
            """
            attribute vec4 a_Position;
            attribute vec2 a_TexCoord;
            varying vec2 v_TexCoord;
            void main() {
                gl_Position = a_Position;
                v_TexCoord = a_TexCoord;
            }
            """.trimIndent()
        )
        val fs = compileShader(
            GLES20.GL_FRAGMENT_SHADER,
            """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 v_TexCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, v_TexCoord);
            }
            """.trimIndent()
        )
        shaderProgram = GLES20.glCreateProgram().also { prog ->
            GLES20.glAttachShader(prog, vs)
            GLES20.glAttachShader(prog, fs)
            GLES20.glLinkProgram(prog)
        }
        positionAttrib = GLES20.glGetAttribLocation(shaderProgram, "a_Position")
        texCoordAttrib = GLES20.glGetAttribLocation(shaderProgram, "a_TexCoord")
        textureUniform = GLES20.glGetUniformLocation(shaderProgram, "sTexture")
        boundSession = null
        hasValidTexCoords = false
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportW = width.coerceAtLeast(1)
        viewportH = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, viewportW, viewportH)
        controller.setViewport(viewportW, viewportH)

        displayRotation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.display?.rotation ?: Surface.ROTATION_0
        } else {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            @Suppress("DEPRECATION")
            wm.defaultDisplay.rotation
        }
        hasValidTexCoords = false
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        synchronized(controller.sessionLock) {
            val session = controller.session ?: return
            try {
                if (boundSession !== session) {
                    session.setCameraTextureName(cameraTextureId)
                    boundSession = session
                    hasValidTexCoords = false
                }
                session.setDisplayGeometry(displayRotation, viewportW, viewportH)
                val frame = session.update()

                if (frame.timestamp == 0L) return

                if (!hasValidTexCoords || frame.hasDisplayGeometryChanged()) {
                    quadVertices.position(0)
                    transformedTexCoords.position(0)
                    frame.transformCoordinates2d(
                        Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,
                        quadVertices,
                        Coordinates2d.TEXTURE_NORMALIZED,
                        transformedTexCoords
                    )
                    hasValidTexCoords = true
                }

                GLES20.glDisable(GLES20.GL_DEPTH_TEST)
                GLES20.glDepthMask(false)
                GLES20.glUseProgram(shaderProgram)

                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTextureId)
                GLES20.glUniform1i(textureUniform, 0)

                quadVertices.position(0)
                GLES20.glVertexAttribPointer(positionAttrib, 2, GLES20.GL_FLOAT, false, 0, quadVertices)
                GLES20.glEnableVertexAttribArray(positionAttrib)

                transformedTexCoords.position(0)
                GLES20.glVertexAttribPointer(texCoordAttrib, 2, GLES20.GL_FLOAT, false, 0, transformedTexCoords)
                GLES20.glEnableVertexAttribArray(texCoordAttrib)

                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                GLES20.glDisableVertexAttribArray(positionAttrib)
                GLES20.glDisableVertexAttribArray(texCoordAttrib)
                GLES20.glDepthMask(true)

                controller.onFrameUpdate(frame)

                pendingCaptureCallback?.let { cb ->
                    pendingCaptureCallback = null
                    val bmp = readPixelsToBitmap(viewportW, viewportH)
                    cb(bmp)
                }
            } catch (_: Throwable) {
                // Ignore transient lifecycle errors
            }
        }
    }

    private fun readPixelsToBitmap(w: Int, h: Int): Bitmap {
        val pixels = IntArray(w * h)
        val buffer = IntBuffer.wrap(pixels)
        buffer.position(0)
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buffer)
        val flipped = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val rgba = pixels[y * w + x]
                val argb = (rgba and -0x100ff00) or ((rgba shl 16) and 0x00FF0000) or ((rgba shr 16) and 0x000000FF)
                flipped[(h - 1 - y) * w + x] = argb
            }
        }
        return Bitmap.createBitmap(flipped, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        return shader
    }
}
