package com.example.continuousrecorder.vision

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PointF
import android.graphics.RectF
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseDetector
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions

/**
 * Unified CameraX [ImageAnalysis.Analyzer] that coordinates optional ML Kit Face Detection,
 * on-device Reference Face Matching, and Full-Body Pose Detection (`STREAM_MODE`) on a single
 * `ImageAnalysis` pipeline (`STRATEGY_KEEP_ONLY_LATEST`).
 */
class VisionAnalyzer(
    private val isFrontCamera: Boolean,
    private val enableFace: Boolean,
    private val enablePose: Boolean,
    private val embeddingExtractor: FaceEmbeddingExtractor? = null,
    private val referenceEmbedding: FloatArray? = null,
    private val matchThreshold: Float = 0.72f,
    private val onFacesDetected: (FaceDetectionResult) -> Unit,
    private val onPoseDetected: (PoseDetectionResult) -> Unit
) : ImageAnalysis.Analyzer {

    private val faceDetector: FaceDetector? = if (enableFace) {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
                .enableTracking()
                .build()
        )
    } else {
        null
    }

    private val poseDetector: PoseDetector? = if (enablePose) {
        PoseDetection.getClient(
            PoseDetectorOptions.Builder()
                .setDetectorMode(PoseDetectorOptions.STREAM_MODE)
                .build()
        )
    } else {
        null
    }

    @Volatile
    private var isClosed = false

    @Volatile
    private var isPaused = false

    fun setPaused(paused: Boolean) {
        isPaused = paused
    }

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        if (isClosed || isPaused || (!enableFace && !enablePose)) {
            imageProxy.close()
            return
        }

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }

        val rotationDegrees = imageProxy.imageInfo.rotationDegrees
        val isRotated90Or270 = rotationDegrees == 90 || rotationDegrees == 270
        val uprightWidth = if (isRotated90Or270) imageProxy.height else imageProxy.width
        val uprightHeight = if (isRotated90Or270) imageProxy.width else imageProxy.height

        var handedOffToTasks = false
        try {
            val inputImage = InputImage.fromMediaImage(mediaImage, rotationDegrees)
            val pendingTasks = mutableListOf<Task<*>>()

            faceDetector?.let { detector ->
                val faceTask = detector.process(inputImage)
                    .addOnSuccessListener { faces ->
                        if (!isClosed && !isPaused) {
                            val uprightBitmap = if (
                                faces.isNotEmpty() &&
                                referenceEmbedding != null &&
                                embeddingExtractor != null
                            ) {
                                extractUprightBitmapSafely(imageProxy, rotationDegrees)
                            } else {
                                null
                            }

                            val mapped = faces.map { face ->
                                mapFace(
                                    face = face,
                                    width = uprightWidth.toFloat(),
                                    height = uprightHeight.toFloat(),
                                    uprightBitmap = uprightBitmap
                                )
                            }
                            uprightBitmap?.recycle()
                            onFacesDetected(FaceDetectionResult(mapped, uprightWidth, uprightHeight))
                        }
                    }
                    .addOnFailureListener { exc ->
                        Log.w(TAG, "ML Kit face detection failed", exc)
                    }
                pendingTasks.add(faceTask)
            }

            poseDetector?.let { detector ->
                val poseTask = detector.process(inputImage)
                    .addOnSuccessListener { pose ->
                        if (!isClosed && !isPaused) {
                            val mapped = mapPose(pose, uprightWidth, uprightHeight)
                            onPoseDetected(mapped)
                        }
                    }
                    .addOnFailureListener { exc ->
                        Log.w(TAG, "ML Kit pose detection failed", exc)
                    }
                pendingTasks.add(poseTask)
            }

            if (pendingTasks.isEmpty()) {
                imageProxy.close()
                return
            }

            handedOffToTasks = true
            Tasks.whenAllComplete(pendingTasks)
                .addOnCompleteListener {
                    imageProxy.close()
                }
        } catch (exc: Exception) {
            Log.w(TAG, "Error preparing InputImage for VisionAnalyzer", exc)
            if (!handedOffToTasks) {
                imageProxy.close()
            }
        } finally {
            if (!handedOffToTasks) {
                imageProxy.close()
            }
        }
    }

    private fun extractUprightBitmapSafely(imageProxy: ImageProxy, rotationDegrees: Int): Bitmap? {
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
            Log.w(TAG, "OOM converting frame to bitmap for face matching", oom)
            null
        } catch (exc: Exception) {
            Log.w(TAG, "Failed converting frame to bitmap for face matching", exc)
            null
        }
    }

    private fun mapFace(
        face: Face,
        width: Float,
        height: Float,
        uprightBitmap: Bitmap?
    ): DetectedFace {
        val box = normalizeBoundingBox(
            left = face.boundingBox.left.toFloat(),
            top = face.boundingBox.top.toFloat(),
            right = face.boundingBox.right.toFloat(),
            bottom = face.boundingBox.bottom.toFloat(),
            width = width,
            height = height,
            mirrorHorizontally = isFrontCamera
        )

        var isMatched = false
        var confidence = 0f
        val refEmb = referenceEmbedding
        val extractor = embeddingExtractor
        val adjustedRoll = if (isFrontCamera) -face.headEulerAngleZ else face.headEulerAngleZ

        if (uprightBitmap != null && refEmb != null && extractor != null) {
            try {
                val cropLeft = (box.left * uprightBitmap.width).toInt().coerceIn(0, uprightBitmap.width - 1)
                val cropTop = (box.top * uprightBitmap.height).toInt().coerceIn(0, uprightBitmap.height - 1)
                val cropRight = (box.right * uprightBitmap.width).toInt().coerceIn(cropLeft + 1, uprightBitmap.width)
                val cropBottom = (box.bottom * uprightBitmap.height).toInt().coerceIn(cropTop + 1, uprightBitmap.height)
                val rawCrop = Bitmap.createBitmap(
                    uprightBitmap,
                    cropLeft,
                    cropTop,
                    cropRight - cropLeft,
                    cropBottom - cropTop
                )
                val alignedCrop = if (kotlin.math.abs(adjustedRoll) >= 2f) {
                    val m = Matrix().apply { postRotate(adjustedRoll) }
                    Bitmap.createBitmap(rawCrop, 0, 0, rawCrop.width, rawCrop.height, m, true).also {
                        if (it !== rawCrop) rawCrop.recycle()
                    }
                } else {
                    rawCrop
                }
                val liveEmb = extractor.extractEmbedding(alignedCrop)
                alignedCrop.recycle()
                val sim = FaceEmbeddingExtractor.cosineSimilarity(liveEmb, refEmb)
                confidence = sim.coerceIn(0f, 1f)
                isMatched = sim >= matchThreshold
            } catch (exc: Exception) {
                Log.w(TAG, "Face match comparison error", exc)
            }
        }

        val landmarkTypes = listOf(
            FaceLandmark.LEFT_EYE,
            FaceLandmark.RIGHT_EYE,
            FaceLandmark.NOSE_BASE,
            FaceLandmark.MOUTH_LEFT,
            FaceLandmark.MOUTH_RIGHT,
            FaceLandmark.MOUTH_BOTTOM
        )
        val landmarks = landmarkTypes.mapNotNull { type ->
            face.getLandmark(type)?.position?.let { pos ->
                normalizePoint(pos.x, pos.y, width, height, isFrontCamera)
            }
        }

        return DetectedFace(
            trackingId = face.trackingId,
            boundingBox = box,
            landmarks = landmarks,
            headEulerAngleZ = adjustedRoll,
            isMatched = isMatched,
            matchConfidence = confidence
        )
    }

    private fun mapPose(pose: Pose, width: Int, height: Int): PoseDetectionResult {
        val w = width.toFloat()
        val h = height.toFloat()
        val minConfidence = 0.5f

        val jointTypes = listOf(
            PoseLandmark.LEFT_SHOULDER,
            PoseLandmark.RIGHT_SHOULDER,
            PoseLandmark.LEFT_ELBOW,
            PoseLandmark.RIGHT_ELBOW,
            PoseLandmark.LEFT_WRIST,
            PoseLandmark.RIGHT_WRIST,
            PoseLandmark.LEFT_HIP,
            PoseLandmark.RIGHT_HIP,
            PoseLandmark.LEFT_KNEE,
            PoseLandmark.RIGHT_KNEE,
            PoseLandmark.LEFT_ANKLE,
            PoseLandmark.RIGHT_ANKLE
        )

        val normalizedPoints = mutableMapOf<Int, PointF>()
        for (type in jointTypes) {
            val landmark = pose.getPoseLandmark(type)
            if (landmark != null && landmark.inFrameLikelihood >= minConfidence) {
                normalizedPoints[type] = normalizePoint(
                    x = landmark.position.x,
                    y = landmark.position.y,
                    width = w,
                    height = h,
                    mirrorHorizontally = isFrontCamera
                )
            }
        }

        val bonePairs = listOf(
            PoseLandmark.LEFT_SHOULDER to PoseLandmark.RIGHT_SHOULDER,
            PoseLandmark.LEFT_HIP to PoseLandmark.RIGHT_HIP,
            PoseLandmark.LEFT_SHOULDER to PoseLandmark.LEFT_HIP,
            PoseLandmark.RIGHT_SHOULDER to PoseLandmark.RIGHT_HIP,
            PoseLandmark.LEFT_SHOULDER to PoseLandmark.LEFT_ELBOW,
            PoseLandmark.LEFT_ELBOW to PoseLandmark.LEFT_WRIST,
            PoseLandmark.RIGHT_SHOULDER to PoseLandmark.RIGHT_ELBOW,
            PoseLandmark.RIGHT_ELBOW to PoseLandmark.RIGHT_WRIST,
            PoseLandmark.LEFT_HIP to PoseLandmark.LEFT_KNEE,
            PoseLandmark.LEFT_KNEE to PoseLandmark.LEFT_ANKLE,
            PoseLandmark.RIGHT_HIP to PoseLandmark.RIGHT_KNEE,
            PoseLandmark.RIGHT_KNEE to PoseLandmark.RIGHT_ANKLE
        )

        val bones = bonePairs.mapNotNull { (a, b) ->
            val pA = normalizedPoints[a]
            val pB = normalizedPoints[b]
            if (pA != null && pB != null) pA to pB else null
        }

        return PoseDetectionResult(
            bones = bones,
            joints = normalizedPoints.values.toList(),
            sourceWidth = width,
            sourceHeight = height
        )
    }

    private fun normalizeBoundingBox(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        width: Float,
        height: Float,
        mirrorHorizontally: Boolean
    ): RectF {
        if (width <= 0f || height <= 0f) return RectF()
        val normLeft = (left / width).coerceIn(0f, 1f)
        val normTop = (top / height).coerceIn(0f, 1f)
        val normRight = (right / width).coerceIn(0f, 1f)
        val normBottom = (bottom / height).coerceIn(0f, 1f)

        return if (mirrorHorizontally) {
            RectF(1f - normRight, normTop, 1f - normLeft, normBottom)
        } else {
            RectF(normLeft, normTop, normRight, normBottom)
        }
    }

    private fun normalizePoint(
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        mirrorHorizontally: Boolean
    ): PointF {
        if (width <= 0f || height <= 0f) return PointF()
        val normX = (x / width).coerceIn(0f, 1f)
        val normY = (y / height).coerceIn(0f, 1f)
        return PointF(if (mirrorHorizontally) 1f - normX else normX, normY)
    }

    fun close() {
        isClosed = true
        faceDetector?.let { runCatching { it.close() } }
        poseDetector?.let { runCatching { it.close() } }
    }

    companion object {
        private const val TAG = "VisionAnalyzer"
    }
}
