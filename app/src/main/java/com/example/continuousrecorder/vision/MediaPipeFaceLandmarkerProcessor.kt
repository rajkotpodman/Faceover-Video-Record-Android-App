package com.example.continuousrecorder.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PointF
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Extracted facial blendshape scores and 3D head orientation from MediaPipe Face Landmarker.
 */
data class ExpressionMetrics(
    val eyeBlinkLeft: Float = 0f,
    val eyeBlinkRight: Float = 0f,
    val jawOpen: Float = 0f,
    val mouthClose: Float = 0f,
    val mouthSmileLeft: Float = 0f,
    val mouthSmileRight: Float = 0f,
    val browInnerUp: Float = 0f,
    val yawDeg: Float = 0f,
    val pitchDeg: Float = 0f,
    val rollDeg: Float = 0f
)

/**
 * 478-landmark MediaPipe face output mapped to upright normalized `[0f..1f]` coordinates.
 */
data class ExpressionFaceResult(
    val landmarks: List<List<PointF>>,
    val ovalPairs: List<Pair<Int, Int>>,
    val metrics: ExpressionMetrics?,
    val sourceWidth: Int,
    val sourceHeight: Int
)

/**
 * CameraX [ImageAnalysis.Analyzer] powered by MediaPipe Tasks Vision [FaceLandmarker]
 * in `RunningMode.LIVE_STREAM` with 478 landmarks, 52 blendshapes, and 3D head pose.
 */
class MediaPipeFaceLandmarkerProcessor private constructor(
    private val isFrontCamera: Boolean,
    private val landmarker: FaceLandmarker,
    private val onResult: (ExpressionFaceResult) -> Unit
) : ImageAnalysis.Analyzer {

    @Volatile
    private var isClosed = false

    @Volatile
    private var isPaused = false

    private val isInferenceInFlight = AtomicBoolean(false)
    private var lastSubmittedAtMs = 0L
    private var lastTimestampMs = 0L

    fun setPaused(paused: Boolean) {
        isPaused = paused
        if (paused) {
            isInferenceInFlight.set(false)
        }
    }

    override fun analyze(imageProxy: ImageProxy) {
        if (isClosed || isPaused) {
            imageProxy.close()
            return
        }

        val now = SystemClock.uptimeMillis()
        // Automatic latency throttling: drop frames if inference is busy or frame interval < 33ms
        if (isInferenceInFlight.get() && (now - lastSubmittedAtMs) < INFERENCE_TIMEOUT_MS) {
            imageProxy.close()
            return
        }
        if ((now - lastSubmittedAtMs) < MIN_FRAME_INTERVAL_MS) {
            imageProxy.close()
            return
        }

        try {
            val rotationDegrees = imageProxy.imageInfo.rotationDegrees
            val uprightBitmap = extractUprightBitmap(imageProxy, rotationDegrees)
            if (uprightBitmap != null) {
                val mpImage = BitmapImageBuilder(uprightBitmap).build()
                val timestampMs = if (now <= lastTimestampMs) lastTimestampMs + 1L else now
                lastTimestampMs = timestampMs
                lastSubmittedAtMs = now
                isInferenceInFlight.set(true)

                landmarker.detectAsync(mpImage, timestampMs)
                uprightBitmap.recycle()
            }
        } catch (exc: Throwable) {
            isInferenceInFlight.set(false)
            Log.w(TAG, "MediaPipe detectAsync frame error", exc)
        } finally {
            imageProxy.close()
        }
    }

    private fun extractUprightBitmap(imageProxy: ImageProxy, rotationDegrees: Int): Bitmap? {
        return try {
            val raw = imageProxy.toBitmap()
            if (rotationDegrees == 0 && !isFrontCamera) return raw

            val matrix = Matrix().apply {
                if (rotationDegrees != 0) postRotate(rotationDegrees.toFloat())
                if (isFrontCamera) postScale(-1f, 1f)
            }
            val transformed = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
            if (transformed !== raw) raw.recycle()
            transformed
        } catch (oom: OutOfMemoryError) {
            Log.w(TAG, "OOM converting frame for MediaPipe", oom)
            null
        } catch (exc: Exception) {
            Log.w(TAG, "Failed converting frame for MediaPipe", exc)
            null
        }
    }

    fun close() {
        isClosed = true
        runCatching { landmarker.close() }
    }

    companion object {
        private const val TAG = "MediaPipeFaceLandmarker"
        private const val MODEL_ASSET_NAME = "face_landmarker.task"
        private const val MIN_FRAME_INTERVAL_MS = 33L
        private const val INFERENCE_TIMEOUT_MS = 150L

        private val ovalConnections: List<Pair<Int, Int>> by lazy {
            FaceLandmarker.FACE_LANDMARKS_FACE_OVAL.map { it.start() to it.end() }
        }

        /**
         * Attempts to create [MediaPipeFaceLandmarkerProcessor] from `assets/face_landmarker.task`
         * or `filesDir/models/face_landmarker.task`. Returns `null` if the model is missing or
         * initialization fails so the caller can fall back cleanly to ML Kit.
         */
        fun createOrNull(
            context: Context,
            isFrontCamera: Boolean,
            maxFaces: Int = 1,
            onResult: (ExpressionFaceResult) -> Unit,
            onRuntimeError: (Throwable) -> Unit
        ): MediaPipeFaceLandmarkerProcessor? {
            val modelPath = resolveModelPath(context) ?: return null

            return try {
                var holder: MediaPipeFaceLandmarkerProcessor? = null
                val baseOptions = BaseOptions.builder()
                    .setModelAssetPath(modelPath)
                    .build()

                val options = FaceLandmarker.FaceLandmarkerOptions.builder()
                    .setBaseOptions(baseOptions)
                    .setRunningMode(RunningMode.LIVE_STREAM)
                    .setNumFaces(maxFaces.coerceIn(1, 2))
                    .setOutputFaceBlendshapes(true)
                    .setOutputFacialTransformationMatrixes(true)
                    .setResultListener { result, input ->
                        val processor = holder ?: return@setResultListener
                        processor.isInferenceInFlight.set(false)
                        if (processor.isClosed || processor.isPaused) return@setResultListener
                        onResult(
                            mapResult(
                                result = result,
                                width = input.width,
                                height = input.height
                            )
                        )
                    }
                    .setErrorListener { error ->
                        holder?.isInferenceInFlight?.set(false)
                        Log.w(TAG, "MediaPipe FaceLandmarker runtime error", error)
                        onRuntimeError(error)
                    }
                    .build()

                val landmarker = FaceLandmarker.createFromOptions(context, options)
                MediaPipeFaceLandmarkerProcessor(
                    isFrontCamera = isFrontCamera,
                    landmarker = landmarker,
                    onResult = onResult
                ).also { holder = it }
            } catch (exc: Throwable) {
                Log.w(TAG, "Failed to initialize MediaPipe FaceLandmarker", exc)
                null
            }
        }

        private fun resolveModelPath(context: Context): String? {
            val localFile = File(File(context.filesDir, "models"), MODEL_ASSET_NAME)
            if (localFile.exists() && localFile.length() > 0L) {
                return localFile.absolutePath
            }
            return try {
                context.assets.open(MODEL_ASSET_NAME).use { }
                MODEL_ASSET_NAME
            } catch (_: Exception) {
                null
            }
        }

        private fun mapResult(
            result: FaceLandmarkerResult,
            width: Int,
            height: Int
        ): ExpressionFaceResult {
            val allFaces = result.faceLandmarks().map { landmarks ->
                landmarks.map { lm ->
                    PointF(lm.x().coerceIn(0f, 1f), lm.y().coerceIn(0f, 1f))
                }
            }

            val metrics = if (allFaces.isNotEmpty()) {
                extractMetrics(result, allFaces.first())
            } else {
                null
            }

            return ExpressionFaceResult(
                landmarks = allFaces,
                ovalPairs = ovalConnections,
                metrics = metrics,
                sourceWidth = width,
                sourceHeight = height
            )
        }

        private fun extractMetrics(
            result: FaceLandmarkerResult,
            firstFaceLandmarks: List<PointF>
        ): ExpressionMetrics {
            val blendshapeMap = mutableMapOf<String, Float>()
            val blendshapesOpt = result.faceBlendshapes()
            if (blendshapesOpt.isPresent && blendshapesOpt.get().isNotEmpty()) {
                for (category in blendshapesOpt.get()[0]) {
                    blendshapeMap[category.categoryName()] = category.score()
                }
            }

            val (yaw, pitch, roll) = extractHeadPose(result, firstFaceLandmarks)

            return ExpressionMetrics(
                eyeBlinkLeft = blendshapeMap["eyeBlinkLeft"] ?: 0f,
                eyeBlinkRight = blendshapeMap["eyeBlinkRight"] ?: 0f,
                jawOpen = blendshapeMap["jawOpen"] ?: 0f,
                mouthClose = blendshapeMap["mouthClose"] ?: 0f,
                mouthSmileLeft = blendshapeMap["mouthSmileLeft"] ?: 0f,
                mouthSmileRight = blendshapeMap["mouthSmileRight"] ?: 0f,
                browInnerUp = blendshapeMap["browInnerUp"] ?: 0f,
                yawDeg = yaw,
                pitchDeg = pitch,
                rollDeg = roll
            )
        }

        private fun extractHeadPose(
            result: FaceLandmarkerResult,
            landmarks: List<PointF>
        ): Triple<Float, Float, Float> {
            val matrixOpt = result.facialTransformationMatrixes()
            if (matrixOpt.isPresent && matrixOpt.get().isNotEmpty()) {
                val m = matrixOpt.get()[0]
                if (m.size >= 16) {
                    // Column-major 4x4 matrix rotation extraction
                    val r00 = m[0]
                    val r10 = m[1]
                    val r20 = m[2]
                    val r21 = m[6]
                    val r22 = m[10]

                    val sy = sqrt(r00 * r00 + r10 * r10)
                    val pitch = Math.toDegrees(atan2(-r20.toDouble(), sy.toDouble())).toFloat()
                    val yaw = Math.toDegrees(atan2(r21.toDouble(), r22.toDouble())).toFloat()
                    val roll = Math.toDegrees(atan2(r10.toDouble(), r00.toDouble())).toFloat()
                    return Triple(yaw, pitch, roll)
                }
            }

            // Landmark-based fallback (outer eyes 33 & 263, nose tip 1)
            if (landmarks.size > 263) {
                val leftEye = landmarks[33]
                val rightEye = landmarks[263]
                val nose = landmarks[1]
                val roll = Math.toDegrees(
                    atan2((rightEye.y - leftEye.y).toDouble(), (rightEye.x - leftEye.x).toDouble())
                ).toFloat()
                val eyeMidX = (leftEye.x + rightEye.x) * 0.5f
                val eyeMidY = (leftEye.y + rightEye.y) * 0.5f
                val yaw = ((nose.x - eyeMidX) * 90f).coerceIn(-60f, 60f)
                val pitch = ((nose.y - eyeMidY - 0.05f) * 90f).coerceIn(-60f, 60f)
                return Triple(yaw, pitch, roll)
            }

            return Triple(0f, 0f, 0f)
        }
    }
}
