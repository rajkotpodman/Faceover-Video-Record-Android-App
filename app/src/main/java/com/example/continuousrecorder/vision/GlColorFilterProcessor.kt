package com.example.continuousrecorder.vision

import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.util.Log
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import com.example.continuousrecorder.settings.CameraFilter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * OpenGL ES 2.0 [SurfaceProcessor] for CameraX [CameraEffect] that renders real-time
 * color filters AND optional feathered reference face overlays onto both Preview and
 * VideoCapture `.mp4` surfaces.
 */
class GlColorFilterProcessor(
    initialFilter: CameraFilter,
    private val onGlError: (Throwable) -> Unit
) : SurfaceProcessor {

    @Volatile
    var activeFilter: CameraFilter = initialFilter

    @Volatile
    private var overlayBitmap: Bitmap? = null

    @Volatile
    private var overlayTextureDirty: Boolean = false

    @Volatile
    private var overlayFaces: List<DetectedFace> = emptyList()

    @Volatile
    private var overlayEnabled: Boolean = false

    @Volatile
    private var alwaysOverlay: Boolean = false

    private val glExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var pbufferSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    // Camera OES shader
    private var programId = 0
    private var externalTextureId = 0
    private var aPositionLoc = 0
    private var aTexCoordLoc = 0
    private var uTexMatrixLoc = 0
    private var uColorMatrixLoc = 0
    private var uColorOffsetLoc = 0

    // 2D Feathered Face Overlay shader
    private var overlayProgramId = 0
    private var overlayTextureId = 0
    private var overlayAPosLoc = 0
    private var overlayATexLoc = 0
    private var overlayUMvpLoc = 0
    private var overlayUSamplerLoc = 0

    private val outputSurfaces = mutableMapOf<SurfaceOutput, OutputTarget>()
    private val texMatrix = FloatArray(16)
    private val tempMatrix = FloatArray(16)
    private val overlayMvp = FloatArray(16)
    private var isReleased = false

    private data class OutputTarget(
        val surface: Surface,
        val eglSurface: EGLSurface
    )

    private val vertexBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(VERTEX_COORDS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(VERTEX_COORDS)
            position(0)
        }

    private val texCoordBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(TEX_COORDS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(TEX_COORDS)
            position(0)
        }

    private val overlayTexCoordBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(OVERLAY_TEX_COORDS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(OVERLAY_TEX_COORDS)
            position(0)
        }

    fun configureFaceOverlay(bitmap: Bitmap?, enabled: Boolean, alwaysOverlayOnAnyFace: Boolean) {
        overlayBitmap = bitmap
        overlayEnabled = enabled
        alwaysOverlay = alwaysOverlayOnAnyFace
        overlayTextureDirty = bitmap != null
        if (!enabled) {
            overlayFaces = emptyList()
        }
    }

    fun updateDetectedFaces(faces: List<DetectedFace>) {
        overlayFaces = faces
    }

    fun createCameraEffect(targets: Int): CameraEffect {
        return object : CameraEffect(
            targets,
            glExecutor,
            this,
            { exc ->
                Log.w(TAG, "CameraEffect error callback", exc)
                onGlError(exc)
            }
        ) {}
    }

    override fun onInputSurface(request: SurfaceRequest) {
        glExecutor.execute {
            if (isReleased) {
                request.willNotProvideSurface()
                return@execute
            }
            try {
                ensureEglInitialized()
                val surfaceTexture = SurfaceTexture(externalTextureId).apply {
                    setDefaultBufferSize(request.resolution.width, request.resolution.height)
                }
                val inputSurface = Surface(surfaceTexture)

                surfaceTexture.setOnFrameAvailableListener { st ->
                    glExecutor.execute {
                        if (!isReleased) {
                            drawFrame(st)
                        }
                    }
                }

                request.provideSurface(inputSurface, glExecutor) {
                    surfaceTexture.setOnFrameAvailableListener(null)
                    surfaceTexture.release()
                    inputSurface.release()
                }
            } catch (exc: Throwable) {
                Log.w(TAG, "onInputSurface GL failure", exc)
                request.willNotProvideSurface()
                onGlError(exc)
            }
        }
    }

    override fun onOutputSurface(surfaceOutput: SurfaceOutput) {
        glExecutor.execute {
            if (isReleased) {
                surfaceOutput.close()
                return@execute
            }
            try {
                ensureEglInitialized()
                val surface = surfaceOutput.getSurface(glExecutor) {
                    val removed = outputSurfaces.remove(surfaceOutput)
                    if (removed != null && eglDisplay != EGL14.EGL_NO_DISPLAY) {
                        EGL14.eglDestroySurface(eglDisplay, removed.eglSurface)
                    }
                    surfaceOutput.close()
                }
                val eglSurface = EGL14.eglCreateWindowSurface(
                    eglDisplay,
                    eglConfig,
                    surface,
                    intArrayOf(EGL14.EGL_NONE),
                    0
                )
                if (eglSurface == EGL14.EGL_NO_SURFACE) {
                    throw IllegalStateException("eglCreateWindowSurface failed")
                }
                outputSurfaces[surfaceOutput] = OutputTarget(surface, eglSurface)
            } catch (exc: Throwable) {
                Log.w(TAG, "onOutputSurface GL failure", exc)
                surfaceOutput.close()
                onGlError(exc)
            }
        }
    }

    private fun drawFrame(surfaceTexture: SurfaceTexture) {
        try {
            EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)
            surfaceTexture.updateTexImage()
            surfaceTexture.getTransformMatrix(texMatrix)
            val timestampNs = surfaceTexture.timestamp

            uploadOverlayTextureIfNeeded()

            val (colorMat4, colorOffset) = filterUniforms(activeFilter)
            val facesToDraw = if (overlayEnabled && overlayTextureId != 0 && overlayBitmap != null) {
                overlayFaces.filter { it.isMatched || alwaysOverlay }
            } else {
                emptyList()
            }

            for ((surfaceOutput, target) in outputSurfaces.toMap()) {
                if (!EGL14.eglMakeCurrent(eglDisplay, target.eglSurface, target.eglSurface, eglContext)) {
                    // Surface may have been destroyed during Activity transition; skip safely
                    continue
                }
                surfaceOutput.updateTransformMatrix(tempMatrix, texMatrix)
                val outW = surfaceOutput.size.width
                val outH = surfaceOutput.size.height
                GLES20.glViewport(0, 0, outW, outH)

                // 1. Draw camera frame + color filter
                GLES20.glDisable(GLES20.GL_BLEND)
                GLES20.glUseProgram(programId)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, externalTextureId)

                GLES20.glEnableVertexAttribArray(aPositionLoc)
                GLES20.glVertexAttribPointer(aPositionLoc, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)

                GLES20.glEnableVertexAttribArray(aTexCoordLoc)
                GLES20.glVertexAttribPointer(aTexCoordLoc, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)

                GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, tempMatrix, 0)
                GLES20.glUniformMatrix4fv(uColorMatrixLoc, 1, false, colorMat4, 0)
                GLES20.glUniform4fv(uColorOffsetLoc, 1, colorOffset, 0)

                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                // 2. Composite feathered reference face overlays into both Preview & MP4 VideoCapture
                if (facesToDraw.isNotEmpty() && outW > 0 && outH > 0) {
                    val aspect = outW.toFloat() / outH.toFloat()
                    GLES20.glEnable(GLES20.GL_BLEND)
                    GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

                    GLES20.glUseProgram(overlayProgramId)
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTextureId)
                    GLES20.glUniform1i(overlayUSamplerLoc, 1)

                    GLES20.glEnableVertexAttribArray(overlayAPosLoc)
                    GLES20.glVertexAttribPointer(overlayAPosLoc, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)

                    GLES20.glEnableVertexAttribArray(overlayATexLoc)
                    GLES20.glVertexAttribPointer(overlayATexLoc, 2, GLES20.GL_FLOAT, false, 0, overlayTexCoordBuffer)

                    for (face in facesToDraw) {
                        val b = face.boundingBox
                        val ndcCx = ((b.left + b.right) * 0.5f) * 2f - 1f
                        val ndcCy = 1f - ((b.top + b.bottom) * 0.5f) * 2f
                        val halfW = (b.right - b.left).coerceAtLeast(0.02f)
                        val halfH = (b.bottom - b.top).coerceAtLeast(0.02f)

                        Matrix.setIdentityM(overlayMvp, 0)
                        Matrix.translateM(overlayMvp, 0, ndcCx, ndcCy, 0f)
                        Matrix.scaleM(overlayMvp, 0, 1f / aspect, 1f, 1f)
                        Matrix.rotateM(overlayMvp, 0, face.headEulerAngleZ, 0f, 0f, 1f)
                        Matrix.scaleM(overlayMvp, 0, aspect, 1f, 1f)
                        Matrix.scaleM(overlayMvp, 0, halfW, halfH, 1f)

                        GLES20.glUniformMatrix4fv(overlayUMvpLoc, 1, false, overlayMvp, 0)
                        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                    }
                    GLES20.glDisable(GLES20.GL_BLEND)
                }

                EGLExt.eglPresentationTimeANDROID(eglDisplay, target.eglSurface, timestampNs)
                EGL14.eglSwapBuffers(eglDisplay, target.eglSurface)
            }
        } catch (exc: Throwable) {
            Log.w(TAG, "drawFrame GL error", exc)
        }
    }

    private fun uploadOverlayTextureIfNeeded() {
        if (!overlayTextureDirty) return
        overlayTextureDirty = false
        val bmp = overlayBitmap ?: return
        if (overlayTextureId == 0) {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            overlayTextureId = ids[0]
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTextureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
    }

    private fun ensureEglInitialized() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) return

        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
            throw IllegalStateException("Unable to get EGL14 display")
        }
        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
            throw IllegalStateException("Unable to initialize EGL14")
        }

        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
            configs[0] == null
        ) {
            throw IllegalStateException("Unable to choose EGLConfig")
        }
        eglConfig = configs[0]

        val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        if (eglContext == EGL14.EGL_NO_CONTEXT) {
            throw IllegalStateException("Unable to create EGLContext")
        }

        pbufferSurface = EGL14.eglCreatePbufferSurface(
            eglDisplay,
            eglConfig,
            intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE),
            0
        )
        EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)

        programId = createGlProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        aPositionLoc = GLES20.glGetAttribLocation(programId, "aPosition")
        aTexCoordLoc = GLES20.glGetAttribLocation(programId, "aTexCoord")
        uTexMatrixLoc = GLES20.glGetUniformLocation(programId, "uTexMatrix")
        uColorMatrixLoc = GLES20.glGetUniformLocation(programId, "uColorMatrix")
        uColorOffsetLoc = GLES20.glGetUniformLocation(programId, "uColorOffset")

        overlayProgramId = createGlProgram(OVERLAY_VERTEX_SHADER, OVERLAY_FRAGMENT_SHADER)
        overlayAPosLoc = GLES20.glGetAttribLocation(overlayProgramId, "aPosition")
        overlayATexLoc = GLES20.glGetAttribLocation(overlayProgramId, "aTexCoord")
        overlayUMvpLoc = GLES20.glGetUniformLocation(overlayProgramId, "uMvpMatrix")
        overlayUSamplerLoc = GLES20.glGetUniformLocation(overlayProgramId, "uOverlayTex")

        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        externalTextureId = textures[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, externalTextureId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        Matrix.setIdentityM(texMatrix, 0)
    }

    private fun createGlProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vShader)
        GLES20.glAttachShader(prog, fShader)
        GLES20.glLinkProgram(prog)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] != GLES20.GL_TRUE) {
            val err = GLES20.glGetProgramInfoLog(prog)
            GLES20.glDeleteProgram(prog)
            throw IllegalStateException("Program link failed: $err")
        }
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] != GLES20.GL_TRUE) {
            val err = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw IllegalStateException("Shader compile failed: $err")
        }
        return shader
    }

    fun release() {
        isReleased = true
        glExecutor.execute {
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(
                    eglDisplay,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT
                )
                outputSurfaces.values.forEach { EGL14.eglDestroySurface(eglDisplay, it.eglSurface) }
                outputSurfaces.clear()
                if (pbufferSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(eglDisplay, pbufferSurface)
                }
                if (programId != 0) GLES20.glDeleteProgram(programId)
                if (overlayProgramId != 0) GLES20.glDeleteProgram(overlayProgramId)
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                EGL14.eglTerminate(eglDisplay)
            }
            eglDisplay = EGL14.EGL_NO_DISPLAY
            eglContext = EGL14.EGL_NO_CONTEXT
            pbufferSurface = EGL14.EGL_NO_SURFACE
        }
        glExecutor.shutdown()
    }

    companion object {
        private const val TAG = "GlColorFilterProcessor"
        private const val EGL_RECORDABLE_ANDROID = 0x3142

        private val VERTEX_COORDS = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f
        )

        private val TEX_COORDS = floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f
        )

        private val OVERLAY_TEX_COORDS = floatArrayOf(
            0f, 1f,
            1f, 1f,
            0f, 0f,
            1f, 0f
        )

        private const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES sTexture;
            uniform mat4 uColorMatrix;
            uniform vec4 uColorOffset;
            varying vec2 vTexCoord;
            void main() {
                vec4 color = texture2D(sTexture, vTexCoord);
                vec4 transformed = uColorMatrix * color + uColorOffset;
                gl_FragColor = vec4(clamp(transformed.rgb, 0.0, 1.0), color.a);
            }
        """

        private const val OVERLAY_VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uMvpMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = uMvpMatrix * aPosition;
                vTexCoord = aTexCoord.xy;
            }
        """

        private const val OVERLAY_FRAGMENT_SHADER = """
            precision mediump float;
            uniform sampler2D uOverlayTex;
            varying vec2 vTexCoord;
            void main() {
                gl_FragColor = texture2D(uOverlayTex, vTexCoord);
            }
        """

        fun buildAndroidColorMatrix(filter: CameraFilter): ColorMatrix {
            return when (filter) {
                CameraFilter.NONE -> ColorMatrix()
                CameraFilter.GRAYSCALE -> ColorMatrix().apply { setSaturation(0f) }
                CameraFilter.SEPIA -> ColorMatrix(
                    floatArrayOf(
                        0.393f, 0.769f, 0.189f, 0f, 0f,
                        0.349f, 0.686f, 0.168f, 0f, 0f,
                        0.272f, 0.534f, 0.131f, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                CameraFilter.HIGH_CONTRAST -> ColorMatrix(
                    floatArrayOf(
                        1.35f, 0f, 0f, 0f, -38f,
                        0f, 1.35f, 0f, 0f, -38f,
                        0f, 0f, 1.35f, 0f, -38f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                CameraFilter.NIGHT_BOOST -> ColorMatrix(
                    floatArrayOf(
                        1.25f, 0f, 0f, 0f, 34f,
                        0f, 1.25f, 0f, 0f, 34f,
                        0f, 0f, 1.25f, 0f, 34f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                CameraFilter.COOL_TONE -> ColorMatrix(
                    floatArrayOf(
                        0.90f, 0f, 0f, 0f, 0f,
                        0f, 1.00f, 0f, 0f, 4f,
                        0f, 0f, 1.18f, 0f, 16f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            }
        }

        private fun filterUniforms(filter: CameraFilter): Pair<FloatArray, FloatArray> {
            val cm = buildAndroidColorMatrix(filter).array
            val mat4 = floatArrayOf(
                cm[0], cm[5], cm[10], 0f,
                cm[1], cm[6], cm[11], 0f,
                cm[2], cm[7], cm[12], 0f,
                0f, 0f, 0f, 1f
            )
            val offset = floatArrayOf(
                cm[4] / 255f,
                cm[9] / 255f,
                cm[14] / 255f,
                0f
            )
            return mat4 to offset
        }
    }
}
