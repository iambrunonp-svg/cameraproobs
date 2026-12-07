package com.example.camera

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Zero-copy OpenGL ES 2.0 multi-surface renderer.
 * Reads frames from Camera2's SurfaceTexture and renders simultaneously to:
 * 1. Preview SurfaceView (with optional Focus Peaking shader)
 * 2. Low-latency USB/RTSP MediaCodec input Surface (cropped to selected social aspect ratio)
 * 3. Up-to-4K MP4 MediaCodec input Surface (cropped to selected social aspect ratio)
 */
class EglCameraRenderer {

    private val thread = HandlerThread("EglCameraRenderer", Process.THREAD_PRIORITY_URGENT_DISPLAY)
    private val handler: Handler

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var dummySurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var oesTextureId: Int = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var cameraInputSurface: Surface? = null

    private var programNormal: Int = 0
    private var programPeaking: Int = 0

    private val vertexBuffer: FloatBuffer
    private val texCoordBuffer: FloatBuffer
    private val stMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)

    // Output targets
    private var previewTarget: RenderTarget? = null
    private var streamTarget: RenderTarget? = null
    private var recordTarget: RenderTarget? = null

    // Camera / orientation state
    @Volatile var cameraWidth: Int = 1920
    @Volatile var cameraHeight: Int = 1080
    @Volatile var sensorOrientation: Int = 90
    @Volatile var displayRotationDegrees: Int = 0
    @Volatile var isFrontCamera: Boolean = false
    @Volatile var mirrorPreview: Boolean = true
    @Volatile var focusPeakingEnabled: Boolean = false

    @Volatile private var released = false
    private var onCameraInputSurfaceReady: ((Surface) -> Unit)? = null
    private var onFrameRenderedListener: ((Long) -> Unit)? = null

    private data class RenderTarget(
        val surface: Surface,
        var eglSurface: EGLSurface,
        var width: Int,
        var height: Int,
        val isPreview: Boolean
    )

    init {
        val vertices = floatArrayOf(
            -1f, -1f,
             1f, -1f,
            -1f,  1f,
             1f,  1f
        )
        val texCoords = floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f
        )
        vertexBuffer = ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(vertices)
            .apply { position(0) }

        texCoordBuffer = ByteBuffer.allocateDirect(texCoords.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(texCoords)
            .apply { position(0) }

        thread.start()
        handler = Handler(thread.looper)
        handler.post { initEglAndShaders() }
    }

    fun setOnCameraInputSurfaceReady(listener: (Surface) -> Unit) {
        handler.post {
            onCameraInputSurfaceReady = listener
            cameraInputSurface?.let { listener(it) }
        }
    }

    fun setOnFrameRenderedListener(listener: ((Long) -> Unit)?) {
        onFrameRenderedListener = listener
    }

    fun updateCameraBufferSize(width: Int, height: Int, sensorOrient: Int, isFront: Boolean) {
        handler.post {
            cameraWidth = width
            cameraHeight = height
            sensorOrientation = sensorOrient
            isFrontCamera = isFront
            surfaceTexture?.setDefaultBufferSize(width, height)
        }
    }

    fun setPreviewSurface(surface: Surface?, width: Int, height: Int) {
        handler.post {
            if (released) return@post
            previewTarget?.let { old ->
                if (old.eglSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(eglDisplay, old.eglSurface)
                }
                previewTarget = null
            }
            if (surface != null && surface.isValid && width > 0 && height > 0) {
                val eglSurf = createWindowSurface(surface)
                if (eglSurf != EGL14.EGL_NO_SURFACE) {
                    previewTarget = RenderTarget(surface, eglSurf, width, height, isPreview = true)
                }
            }
        }
    }

    fun setStreamEncoderSurface(surface: Surface?, width: Int, height: Int) {
        val latch = CountDownLatch(1)
        handler.post {
            try {
                if (released) return@post
                streamTarget?.let { old ->
                    if (old.eglSurface != EGL14.EGL_NO_SURFACE) {
                        EGL14.eglDestroySurface(eglDisplay, old.eglSurface)
                    }
                    streamTarget = null
                }
                if (surface != null && surface.isValid && width > 0 && height > 0) {
                    val eglSurf = createWindowSurface(surface)
                    if (eglSurf != EGL14.EGL_NO_SURFACE) {
                        streamTarget = RenderTarget(surface, eglSurf, width, height, isPreview = false)
                    }
                }
            } finally {
                latch.countDown()
            }
        }
        latch.await(1500, TimeUnit.MILLISECONDS)
    }

    fun setRecordEncoderSurface(surface: Surface?, width: Int, height: Int) {
        val latch = CountDownLatch(1)
        handler.post {
            try {
                if (released) return@post
                recordTarget?.let { old ->
                    if (old.eglSurface != EGL14.EGL_NO_SURFACE) {
                        EGL14.eglDestroySurface(eglDisplay, old.eglSurface)
                    }
                    recordTarget = null
                }
                if (surface != null && surface.isValid && width > 0 && height > 0) {
                    val eglSurf = createWindowSurface(surface)
                    if (eglSurf != EGL14.EGL_NO_SURFACE) {
                        recordTarget = RenderTarget(surface, eglSurf, width, height, isPreview = false)
                    }
                }
            } finally {
                latch.countDown()
            }
        }
        latch.await(1500, TimeUnit.MILLISECONDS)
    }

    fun release() {
        if (released) return
        released = true
        val latch = CountDownLatch(1)
        handler.post {
            try {
                previewTarget?.let { EGL14.eglDestroySurface(eglDisplay, it.eglSurface) }
                streamTarget?.let { EGL14.eglDestroySurface(eglDisplay, it.eglSurface) }
                recordTarget?.let { EGL14.eglDestroySurface(eglDisplay, it.eglSurface) }
                previewTarget = null
                streamTarget = null
                recordTarget = null

                cameraInputSurface?.release()
                cameraInputSurface = null
                surfaceTexture?.release()
                surfaceTexture = null

                if (oesTextureId != 0) {
                    GLES20.glDeleteTextures(1, intArrayOf(oesTextureId), 0)
                    oesTextureId = 0
                }
                if (programNormal != 0) GLES20.glDeleteProgram(programNormal)
                if (programPeaking != 0) GLES20.glDeleteProgram(programPeaking)

                if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(
                        eglDisplay,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_CONTEXT
                    )
                    if (dummySurface != EGL14.EGL_NO_SURFACE) {
                        EGL14.eglDestroySurface(eglDisplay, dummySurface)
                    }
                    if (eglContext != EGL14.EGL_NO_CONTEXT) {
                        EGL14.eglDestroyContext(eglDisplay, eglContext)
                    }
                    EGL14.eglTerminate(eglDisplay)
                }
                eglDisplay = EGL14.EGL_NO_DISPLAY
                eglContext = EGL14.EGL_NO_CONTEXT
                dummySurface = EGL14.EGL_NO_SURFACE
            } catch (e: Exception) {
                Log.w(TAG, "Error during EGL release", e)
            } finally {
                latch.countDown()
            }
        }
        latch.await(2000, TimeUnit.MILLISECONDS)
        thread.quitSafely()
    }

    private fun initEglAndShaders() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        EGL14.eglInitialize(eglDisplay, version, 0, version, 1)

        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, 1, numConfigs, 0)
        eglConfig = configs[0] ?: throw IllegalStateException("No EGLConfig found")

        val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)

        val pbufferAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        dummySurface = EGL14.eglCreatePbufferSurface(eglDisplay, eglConfig, pbufferAttribs, 0)
        EGL14.eglMakeCurrent(eglDisplay, dummySurface, dummySurface, eglContext)

        programNormal = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER_NORMAL)
        programPeaking = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER_PEAKING)

        val texIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        oesTextureId = texIds[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        val st = SurfaceTexture(oesTextureId).apply {
            setDefaultBufferSize(cameraWidth, cameraHeight)
            setOnFrameAvailableListener({ onCameraFrameAvailable() }, handler)
        }
        surfaceTexture = st
        val surf = Surface(st)
        cameraInputSurface = surf
        onCameraInputSurfaceReady?.invoke(surf)
    }

    private fun createWindowSurface(surface: Surface): EGLSurface {
        return try {
            val attribs = intArrayOf(EGL14.EGL_NONE)
            EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surface, attribs, 0)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create EGLWindowSurface", e)
            EGL14.EGL_NO_SURFACE
        }
    }

    private fun onCameraFrameAvailable() {
        if (released) return
        val st = surfaceTexture ?: return
        try {
            EGL14.eglMakeCurrent(eglDisplay, dummySurface, dummySurface, eglContext)
            st.updateTexImage()
            st.getTransformMatrix(stMatrix)
            val timestampNs = st.timestamp

            previewTarget?.let { drawToTarget(it, timestampNs, usePeaking = focusPeakingEnabled) }
            streamTarget?.let { drawToTarget(it, timestampNs, usePeaking = false) }
            recordTarget?.let { drawToTarget(it, timestampNs, usePeaking = false) }

            onFrameRenderedListener?.invoke(timestampNs)
        } catch (e: Exception) {
            Log.w(TAG, "Frame render error", e)
        }
    }

    private fun drawToTarget(target: RenderTarget, timestampNs: Long, usePeaking: Boolean) {
        if (!target.surface.isValid || target.eglSurface == EGL14.EGL_NO_SURFACE) return
        if (!EGL14.eglMakeCurrent(eglDisplay, target.eglSurface, target.eglSurface, eglContext)) return

        GLES20.glViewport(0, 0, target.width, target.height)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        computeMvpMatrix(target.width, target.height, mirror = target.isPreview && isFrontCamera && mirrorPreview)

        val program = if (usePeaking) programPeaking else programNormal
        GLES20.glUseProgram(program)

        val aPos = GLES20.glGetAttribLocation(program, "aPosition")
        val aTex = GLES20.glGetAttribLocation(program, "aTexCoord")
        val uMvp = GLES20.glGetUniformLocation(program, "uMvpMatrix")
        val uTexMat = GLES20.glGetUniformLocation(program, "uTexMatrix")

        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)

        GLES20.glEnableVertexAttribArray(aTex)
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)

        GLES20.glUniformMatrix4fv(uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(uTexMat, 1, false, stMatrix, 0)

        if (usePeaking) {
            val uTexelSize = GLES20.glGetUniformLocation(program, "uTexelSize")
            GLES20.glUniform2f(uTexelSize, 1.5f / target.width.toFloat(), 1.5f / target.height.toFloat())
        }

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aTex)

        if (!target.isPreview) {
            EGLExt.eglPresentationTimeANDROID(eglDisplay, target.eglSurface, timestampNs)
        }
        EGL14.eglSwapBuffers(eglDisplay, target.eglSurface)
    }

    private fun computeMvpMatrix(dstWidth: Int, dstHeight: Int, mirror: Boolean) {
        val cwRotation = if (isFrontCamera) {
            (sensorOrientation + displayRotationDegrees) % 360
        } else {
            (sensorOrientation - displayRotationDegrees + 360) % 360
        }

        val rotated = (cwRotation == 90 || cwRotation == 270)
        val uprightW = if (rotated) cameraHeight else cameraWidth
        val uprightH = if (rotated) cameraWidth else cameraHeight

        val srcAspect = uprightW.toFloat() / uprightH.toFloat().coerceAtLeast(1f)
        val dstAspect = dstWidth.toFloat() / dstHeight.toFloat().coerceAtLeast(1f)

        val scaleX: Float
        val scaleY: Float
        if (srcAspect > dstAspect) {
            scaleX = srcAspect / dstAspect
            scaleY = 1f
        } else {
            scaleX = 1f
            scaleY = dstAspect / srcAspect
        }

        val mirrorSign = if (mirror) -1f else 1f
        Matrix.setIdentityM(mvpMatrix, 0)
        Matrix.scaleM(mvpMatrix, 0, mirrorSign * scaleX, scaleY, 1f)
        Matrix.rotateM(mvpMatrix, 0, -cwRotation.toFloat(), 0f, 0f, 1f)
    }

    private fun buildProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        return shader
    }

    companion object {
        private const val TAG = "EglCameraRenderer"
        private const val EGL_RECORDABLE_ANDROID = 0x3142

        private const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uMvpMatrix;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = uMvpMatrix * aPosition;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
            }
        """

        private const val FRAGMENT_SHADER_NORMAL = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTexCoord);
            }
        """

        private const val FRAGMENT_SHADER_PEAKING = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES sTexture;
            uniform vec2 uTexelSize;

            float luma(vec3 c) {
                return dot(c, vec3(0.299, 0.587, 0.114));
            }

            void main() {
                vec4 center = texture2D(sTexture, vTexCoord);
                float tl = luma(texture2D(sTexture, vTexCoord + vec2(-uTexelSize.x, -uTexelSize.y)).rgb);
                float tr = luma(texture2D(sTexture, vTexCoord + vec2( uTexelSize.x, -uTexelSize.y)).rgb);
                float bl = luma(texture2D(sTexture, vTexCoord + vec2(-uTexelSize.x,  uTexelSize.y)).rgb);
                float br = luma(texture2D(sTexture, vTexCoord + vec2( uTexelSize.x,  uTexelSize.y)).rgb);
                float gx = (tr + br) - (tl + bl);
                float gy = (bl + br) - (tl + tr);
                float edge = sqrt(gx * gx + gy * gy);
                if (edge > 0.24) {
                    gl_FragColor = mix(center, vec4(0.0, 0.90, 1.0, 1.0), 0.85);
                } else {
                    gl_FragColor = center;
                }
            }
        """
    }
}
