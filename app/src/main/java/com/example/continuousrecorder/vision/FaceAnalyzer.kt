package com.example.continuousrecorder.vision

import android.graphics.PointF
import android.graphics.RectF
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark

/**
 * Dedicated CameraX [ImageAnalysis.Analyzer] powered by ML Kit Face Detection.
 *
 * Runs on a dedicated single-thread executor paired with [ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST]
 * so busy frames are dropped rather than queued. Supports pausing inference when the app is
 * backgrounded/locked and guarantees [ImageProxy.close] on every frame.
 */
class FaceAnalyzer(
    private val isFrontCamera: Boolean,
    private val onFacesDetected: (FaceDetectionResult) -> Unit
) : ImageAnalysis.Analyzer {

    private val detector: FaceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .enableTracking()
            .build()
    )

    @Volatile
    private var isClosed = false

    @Volatile
    private var isPaused = false

    fun setPaused(paused: Boolean) {
        isPaused = paused
    }

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(imageProxy: ImageProxy) {
        if (isClosed || isPaused) {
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

        var handedOffToDetector = false
        try {
            val inputImage = InputImage.fromMediaImage(mediaImage, rotationDegrees)
            handedOffToDetector = true
            detector.process(inputImage)
                .addOnSuccessListener { faces ->
                    if (!isClosed && !isPaused) {
                        val mapped = faces.map { face ->
                            mapFace(
                                face = face,
                                width = uprightWidth.toFloat(),
                                height = uprightHeight.toFloat()
                            )
                        }
                        onFacesDetected(
                            FaceDetectionResult(
                                faces = mapped,
                                sourceWidth = uprightWidth,
                                sourceHeight = uprightHeight
                            )
                        )
                    }
                }
                .addOnFailureListener { exc ->
                    Log.w(TAG, "ML Kit face detection failed for frame", exc)
                }
                .addOnCompleteListener {
                    imageProxy.close()
                }
        } catch (exc: Exception) {
            Log.w(TAG, "Error preparing InputImage for face detection", exc)
            if (!handedOffToDetector) {
                imageProxy.close()
            }
        } finally {
            if (!handedOffToDetector) {
                imageProxy.close()
            }
        }
    }

    private fun mapFace(face: Face, width: Float, height: Float): DetectedFace {
        val box = normalizeBoundingBox(
            left = face.boundingBox.left.toFloat(),
            top = face.boundingBox.top.toFloat(),
            right = face.boundingBox.right.toFloat(),
            bottom = face.boundingBox.bottom.toFloat(),
            width = width,
            height = height,
            mirrorHorizontally = isFrontCamera
        )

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
                normalizePoint(
                    x = pos.x,
                    y = pos.y,
                    width = width,
                    height = height,
                    mirrorHorizontally = isFrontCamera
                )
            }
        }

        return DetectedFace(
            trackingId = face.trackingId,
            boundingBox = box,
            landmarks = landmarks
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
        runCatching { detector.close() }
    }

    companion object {
        private const val TAG = "FaceAnalyzer"
    }
}
