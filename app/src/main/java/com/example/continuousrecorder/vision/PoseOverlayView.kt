package com.example.continuousrecorder.vision

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.util.AttributeSet
import android.view.View
import kotlin.math.max

/**
 * Normalized skeleton bones and joint points in upright image coordinates `[0f..1f]`.
 */
data class PoseDetectionResult(
    val bones: List<Pair<PointF, PointF>>,
    val joints: List<PointF>,
    val sourceWidth: Int,
    val sourceHeight: Int
) {
    val hasPerson: Boolean get() = joints.isNotEmpty()
}

/**
 * Lightweight custom [View] layered over [androidx.camera.view.PreviewView] to draw
 * full-body skeleton lines and joint dots mapped accurately to `FILL_CENTER` preview coordinates.
 * Uses pre-allocated [Paint] objects for zero-allocation rendering.
 */
class PoseOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val bonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
    }

    private val jointFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22C55E")
        style = Paint.Style.FILL
    }

    private val jointOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0B0F17")
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }

    private var currentResult: PoseDetectionResult? = null

    fun updatePose(result: PoseDetectionResult?) {
        currentResult = result
        invalidate()
    }

    fun clear() {
        if (currentResult != null) {
            currentResult = null
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val result = currentResult ?: return
        if (!result.hasPerson || width == 0 || height == 0) return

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

        for ((start, end) in result.bones) {
            canvas.drawLine(
                offsetX + start.x * scaledW,
                offsetY + start.y * scaledH,
                offsetX + end.x * scaledW,
                offsetY + end.y * scaledH,
                bonePaint
            )
        }

        for (joint in result.joints) {
            val cx = offsetX + joint.x * scaledW
            val cy = offsetY + joint.y * scaledH
            canvas.drawCircle(cx, cy, 8f, jointFillPaint)
            canvas.drawCircle(cx, cy, 8f, jointOutlinePaint)
        }
    }
}
