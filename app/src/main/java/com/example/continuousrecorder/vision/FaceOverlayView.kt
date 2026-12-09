package com.example.continuousrecorder.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Normalized face detection data in upright image coordinates `[0f..1f]`.
 */
data class DetectedFace(
    val trackingId: Int?,
    val boundingBox: RectF,
    val landmarks: List<PointF>,
    val headEulerAngleZ: Float = 0f,
    val isMatched: Boolean = false,
    val matchConfidence: Float = 0f
)

/**
 * Snapshot of detected faces along with the upright source frame dimensions.
 */
data class FaceDetectionResult(
    val faces: List<DetectedFace>,
    val sourceWidth: Int,
    val sourceHeight: Int
) {
    val topMatchConfidence: Float
        get() = faces.maxOfOrNull { it.matchConfidence } ?: 0f
}

/**
 * Lightweight custom [View] layered over [androidx.camera.view.PreviewView] to draw:
 * - ML Kit face boxes, tracking IDs, landmarks, and `MATCHED` badges
 * - Softly feathered, oval-clipped reference face overlays with 3D head-pose (`Camera` matrix),
 *   blink (`eyeBlinkLeft`/`eyeBlinkRight`), and mouth-open (`jawOpen`) `drawBitmapMesh` animation
 * - Optional 478-point wireframe mesh & live expression debug metrics
 */
class FaceOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var showTrackingIds: Boolean = true
    var showLandmarks: Boolean = true
    var showMatchedFaceOverlay: Boolean = false
    var alwaysOverlayOnAnyFace: Boolean = false
    var glEffectHandlesPreviewOverlay: Boolean = false
    var showExpressionDebugMesh: Boolean = false

    init {
        setWillNotDraw(false)
    }

    private var referenceFaceBitmap: Bitmap? = null

    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22C55E")
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
    }

    private val boxFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1A22C55E")
        style = Paint.Style.FILL
    }

    private val matchedBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F59E0B")
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }

    private val matchedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#24F59E0B")
        style = Paint.Style.FILL
    }

    private val matchedBadgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E6F59E0B")
        style = Paint.Style.FILL
    }

    private val matchedBadgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0B0F17")
        textSize = 30f
        isFakeBoldText = true
    }

    private val landmarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.FILL
    }

    private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CC0B0F17")
        style = Paint.Style.FILL
    }

    private val labelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F8FAFC")
        textSize = 28f
    }

    // Subtle skin-tone / ambient lighting softness filter for natural blending
    private val overlayBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        alpha = 235
        colorFilter = ColorMatrixColorFilter(
            ColorMatrix(
                floatArrayOf(
                    0.96f, 0f, 0f, 0f, -4f,
                    0f, 0.96f, 0f, 0f, -4f,
                    0f, 0f, 0.94f, 0f, -4f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
    }

    private val mouthInteriorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CC2A0808")
        style = Paint.Style.FILL
    }

    private val meshPointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.FILL
    }

    private val ovalContourPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22C55E")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    private val camera3D = Camera()
    private val camera3DMatrix = Matrix()
    private val ovalClipPath = Path()
    private val mouthRect = RectF()
    private val drawRect = RectF()
    private val labelRect = RectF()
    private val meshVerts = FloatArray((MESH_COLS + 1) * (MESH_ROWS + 1) * 2)

    private var currentResult: FaceDetectionResult? = null
    private var currentExpressionResult: ExpressionFaceResult? = null

    fun setReferenceFaceOverlay(
        bitmap: Bitmap?,
        enabled: Boolean,
        alwaysOverlay: Boolean = false,
        glHandlesPreview: Boolean = false
    ) {
        referenceFaceBitmap = bitmap
        showMatchedFaceOverlay = enabled
        alwaysOverlayOnAnyFace = alwaysOverlay
        glEffectHandlesPreviewOverlay = glHandlesPreview
        postInvalidate()
    }

    fun setExpressionDebugMeshEnabled(enabled: Boolean) {
        if (showExpressionDebugMesh != enabled) {
            showExpressionDebugMesh = enabled
            postInvalidate()
        }
    }

    fun updateFaces(result: FaceDetectionResult?) {
        currentResult = result
        postInvalidate()
    }

    fun updateExpression(result: ExpressionFaceResult?) {
        currentExpressionResult = result
        postInvalidate()
    }

    fun clear() {
        if (currentResult != null || currentExpressionResult != null) {
            currentResult = null
            currentExpressionResult = null
            postInvalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return

        currentExpressionResult?.let { expr ->
            if (expr.landmarks.isNotEmpty()) {
                drawExpressionFace(canvas, expr)
            }
        }

        val result = currentResult ?: return
        if (result.faces.isEmpty()) return

        val srcW = result.sourceWidth.toFloat().coerceAtLeast(1f)
        val srcH = result.sourceHeight.toFloat().coerceAtLeast(1f)
        val viewW = width.toFloat()
        val viewH = height.toFloat()

        // Match PreviewView's default FILL_CENTER scale & center-crop offsets
        val scale = max(viewW / srcW, viewH / srcH)
        val scaledW = srcW * scale
        val scaledH = srcH * scale
        val offsetX = (viewW - scaledW) / 2f
        val offsetY = (viewH - scaledH) / 2f

        val refBitmap = referenceFaceBitmap

        for (face in result.faces) {
            drawRect.set(
                offsetX + face.boundingBox.left * scaledW,
                offsetY + face.boundingBox.top * scaledH,
                offsetX + face.boundingBox.right * scaledW,
                offsetY + face.boundingBox.bottom * scaledH
            )

            // Optional aligned reference face overlay on matched face (or any face in Test Match mode)
            val shouldDrawOverlay =
                showMatchedFaceOverlay && refBitmap != null && (face.isMatched || alwaysOverlayOnAnyFace)
            if (shouldDrawOverlay) {
                if (!glEffectHandlesPreviewOverlay && refBitmap != null) {
                    canvas.save()
                    canvas.rotate(-face.headEulerAngleZ, drawRect.centerX(), drawRect.centerY())
                    canvas.drawBitmap(refBitmap, null, drawRect, overlayBitmapPaint)
                    canvas.restore()
                }
                continue
            }

            if (face.isMatched) {
                canvas.drawRoundRect(drawRect, 18f, 18f, matchedFillPaint)
                canvas.drawRoundRect(drawRect, 18f, 18f, matchedBoxPaint)

                val pct = (face.matchConfidence * 100f).roundToInt().coerceIn(0, 100)
                val badgeText = "MATCHED $pct%"
                val textWidth = matchedBadgeTextPaint.measureText(badgeText)
                val padH = 14f
                val top = (drawRect.top - 46f).coerceAtLeast(4f)
                labelRect.set(
                    drawRect.left,
                    top,
                    drawRect.left + textWidth + padH * 2f,
                    top + 38f
                )
                canvas.drawRoundRect(labelRect, 12f, 12f, matchedBadgeBgPaint)
                canvas.drawText(
                    badgeText,
                    labelRect.left + padH,
                    labelRect.bottom - 9f,
                    matchedBadgeTextPaint
                )
            } else {
                canvas.drawRoundRect(drawRect, 18f, 18f, boxFillPaint)
                canvas.drawRoundRect(drawRect, 18f, 18f, boxPaint)

                if (showTrackingIds && (face.trackingId != null || face.matchConfidence > 0f)) {
                    val label = buildString {
                        if (face.trackingId != null) append("ID #${face.trackingId}")
                        if (face.matchConfidence > 0f) {
                            if (isNotEmpty()) append(" · ")
                            append("${(face.matchConfidence * 100f).roundToInt()}%")
                        }
                    }
                    val textWidth = labelTextPaint.measureText(label)
                    val padH = 12f
                    val top = (drawRect.top - 42f).coerceAtLeast(4f)
                    labelRect.set(
                        drawRect.left,
                        top,
                        drawRect.left + textWidth + padH * 2f,
                        top + 36f
                    )
                    canvas.drawRoundRect(labelRect, 10f, 10f, labelBgPaint)
                    canvas.drawText(
                        label,
                        labelRect.left + padH,
                        labelRect.bottom - 6f,
                        labelTextPaint
                    )
                }
            }

            if (showLandmarks) {
                for (pt in face.landmarks) {
                    val cx = offsetX + pt.x * scaledW
                    val cy = offsetY + pt.y * scaledH
                    canvas.drawCircle(cx, cy, 5.5f, landmarkPaint)
                }
            }
        }
    }

    private fun drawExpressionFace(canvas: Canvas, expr: ExpressionFaceResult) {
        val srcW = expr.sourceWidth.toFloat().coerceAtLeast(1f)
        val srcH = expr.sourceHeight.toFloat().coerceAtLeast(1f)
        val viewW = width.toFloat()
        val viewH = height.toFloat()

        val scale = max(viewW / srcW, viewH / srcH)
        val scaledW = srcW * scale
        val scaledH = srcH * scale
        val offsetX = (viewW - scaledW) / 2f
        val offsetY = (viewH - scaledH) / 2f

        val refBitmap = referenceFaceBitmap
        val metrics = expr.metrics
        val firstFace = expr.landmarks.firstOrNull()

        // 1. Draw animated 3D expression-driven reference face overlay clipped to face oval
        if (firstFace != null && showMatchedFaceOverlay && refBitmap != null) {
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxX = Float.MIN_VALUE
            var maxY = Float.MIN_VALUE
            for (pt in firstFace) {
                val vx = offsetX + pt.x * scaledW
                val vy = offsetY + pt.y * scaledH
                if (vx < minX) minX = vx
                if (vy < minY) minY = vy
                if (vx > maxX) maxX = vx
                if (vy > maxY) maxY = vy
            }
            if (maxX > minX && maxY > minY) {
                drawRect.set(minX, minY, maxX, maxY)
                buildFaceOvalClipPath(firstFace, expr.ovalPairs, offsetX, offsetY, scaledW, scaledH)

                canvas.save()
                if (!ovalClipPath.isEmpty) {
                    canvas.clipPath(ovalClipPath)
                }

                // 3D Head-Pose perspective tilt via android.graphics.Camera
                if (metrics != null) {
                    apply3dHeadPoseMatrix(
                        cx = drawRect.centerX(),
                        cy = drawRect.centerY(),
                        yawDeg = metrics.yawDeg,
                        pitchDeg = metrics.pitchDeg,
                        rollDeg = metrics.rollDeg
                    )
                    canvas.concat(camera3DMatrix)
                }

                // Build deformed mesh grid for eye blinks & jawOpen mouth movement
                buildExpressionDeformedMesh(
                    rect = drawRect,
                    blinkLeft = metrics?.eyeBlinkLeft ?: 0f,
                    blinkRight = metrics?.eyeBlinkRight ?: 0f,
                    jawOpen = metrics?.jawOpen ?: 0f
                )
                canvas.drawBitmapMesh(
                    refBitmap,
                    MESH_COLS,
                    MESH_ROWS,
                    meshVerts,
                    0,
                    null,
                    0,
                    overlayBitmapPaint
                )

                // Shaded mouth interior depth when jawOpen increases
                val jaw = metrics?.jawOpen ?: 0f
                if (jaw > 0.12f && firstFace.size > 291) {
                    val leftCorner = firstFace[61]
                    val rightCorner = firstFace[291]
                    val upperLip = firstFace[13]
                    val lowerLip = firstFace[14]
                    val mLeft = offsetX + leftCorner.x * scaledW
                    val mRight = offsetX + rightCorner.x * scaledW
                    val mTop = offsetY + upperLip.y * scaledH
                    val mBottom = offsetY + lowerLip.y * scaledH
                    if (mRight > mLeft && mBottom > mTop) {
                        mouthRect.set(mLeft, mTop, mRight, mBottom)
                        mouthInteriorPaint.alpha = ((jaw * 240f).toInt()).coerceIn(60, 220)
                        canvas.drawOval(mouthRect, mouthInteriorPaint)
                    }
                }
                canvas.restore()
            }
        }

        // 2. Optional Debug Wireframe Mesh & Live Expression Metrics
        if (showExpressionDebugMesh) {
            for (faceLandmarks in expr.landmarks) {
                for ((startIdx, endIdx) in expr.ovalPairs) {
                    if (startIdx < faceLandmarks.size && endIdx < faceLandmarks.size) {
                        val p0 = faceLandmarks[startIdx]
                        val p1 = faceLandmarks[endIdx]
                        canvas.drawLine(
                            offsetX + p0.x * scaledW,
                            offsetY + p0.y * scaledH,
                            offsetX + p1.x * scaledW,
                            offsetY + p1.y * scaledH,
                            ovalContourPaint
                        )
                    }
                }
                for (pt in faceLandmarks) {
                    canvas.drawCircle(
                        offsetX + pt.x * scaledW,
                        offsetY + pt.y * scaledH,
                        2.5f,
                        meshPointPaint
                    )
                }
            }

            metrics?.let { m ->
                val bL = (m.eyeBlinkLeft * 100f).roundToInt()
                val bR = (m.eyeBlinkRight * 100f).roundToInt()
                val jaw = (m.jawOpen * 100f).roundToInt()
                val summary = "Blink L:$bL% R:$bR% · Jaw:$jaw% · Y:${m.yawDeg.roundToInt()}° P:${m.pitchDeg.roundToInt()}° R:${m.rollDeg.roundToInt()}°"
                val textW = labelTextPaint.measureText(summary)
                val padH = 14f
                val top = (height - 430f).coerceAtLeast(180f)
                labelRect.set(20f, top, (20f + textW + padH * 2f).coerceAtMost(viewW - 20f), top + 40f)
                canvas.drawRoundRect(labelRect, 12f, 12f, labelBgPaint)
                canvas.drawText(summary, labelRect.left + padH, labelRect.bottom - 9f, labelTextPaint)
            }
        }
    }

    private fun buildFaceOvalClipPath(
        landmarks: List<PointF>,
        ovalPairs: List<Pair<Int, Int>>,
        offsetX: Float,
        offsetY: Float,
        scaledW: Float,
        scaledH: Float
    ) {
        ovalClipPath.reset()
        if (ovalPairs.isEmpty()) return

        // Walk connected oval segments into a closed polygon path
        val adj = mutableMapOf<Int, Int>()
        for ((s, e) in ovalPairs) {
            adj[s] = e
        }
        val startNode = ovalPairs.first().first
        var curr: Int? = startNode
        var steps = 0
        while (curr != null && steps <= ovalPairs.size) {
            if (curr < landmarks.size) {
                val pt = landmarks[curr]
                val vx = offsetX + pt.x * scaledW
                val vy = offsetY + pt.y * scaledH
                if (steps == 0) ovalClipPath.moveTo(vx, vy) else ovalClipPath.lineTo(vx, vy)
            }
            curr = adj[curr]
            steps++
            if (curr == startNode) break
        }
        ovalClipPath.close()
    }

    private fun apply3dHeadPoseMatrix(
        cx: Float,
        cy: Float,
        yawDeg: Float,
        pitchDeg: Float,
        rollDeg: Float
    ) {
        camera3D.save()
        camera3D.rotateX((-pitchDeg * 0.55f).coerceIn(-35f, 35f))
        camera3D.rotateY((yawDeg * 0.55f).coerceIn(-35f, 35f))
        camera3D.rotateZ((-rollDeg).coerceIn(-45f, 45f))
        camera3D.getMatrix(camera3DMatrix)
        camera3D.restore()

        camera3DMatrix.preTranslate(-cx, -cy)
        camera3DMatrix.postTranslate(cx, cy)
    }

    private fun buildExpressionDeformedMesh(
        rect: RectF,
        blinkLeft: Float,
        blinkRight: Float,
        jawOpen: Float
    ) {
        val w = rect.width()
        val h = rect.height()
        var idx = 0

        for (row in 0..MESH_ROWS) {
            val v = row.toFloat() / MESH_ROWS
            for (col in 0..MESH_COLS) {
                val u = col.toFloat() / MESH_COLS
                val x = rect.left + u * w
                var y = rect.top + v * h

                // Pinch left eye band (u: 0.16..0.44, v: 0.25..0.45) toward eye center v = 0.35
                if (blinkLeft > 0.08f && u in 0.16f..0.44f && v in 0.25f..0.45f) {
                    val eyeCenterY = rect.top + 0.35f * h
                    y += (eyeCenterY - y) * (blinkLeft * 0.85f).coerceIn(0f, 0.85f)
                }

                // Pinch right eye band (u: 0.56..0.84, v: 0.25..0.45) toward eye center v = 0.35
                if (blinkRight > 0.08f && u in 0.56f..0.84f && v in 0.25f..0.45f) {
                    val eyeCenterY = rect.top + 0.35f * h
                    y += (eyeCenterY - y) * (blinkRight * 0.85f).coerceIn(0f, 0.85f)
                }

                // Stretch lower jaw/mouth band downward when jawOpen increases
                if (jawOpen > 0.08f && u in 0.25f..0.75f && v in 0.65f..0.95f) {
                    val jawFactor = ((v - 0.65f) / 0.30f).coerceIn(0f, 1f)
                    y += jawOpen * 0.14f * h * jawFactor
                }

                meshVerts[idx++] = x
                meshVerts[idx++] = y
            }
        }
    }

    companion object {
        private const val MESH_COLS = 8
        private const val MESH_ROWS = 8
    }
}
