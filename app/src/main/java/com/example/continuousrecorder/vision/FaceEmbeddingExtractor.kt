package com.example.continuousrecorder.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.sqrt

/**
 * Extracts L2-normalized facial feature vectors on-device.
 *
 * Automatically uses TensorFlow Lite (`assets/mobilefacenet.tflite`) if bundled, and safely
 * falls back to a lightweight deterministic spatial-luminance + gradient descriptor when
 * no TFLite model file is present.
 */
class FaceEmbeddingExtractor(context: Context) {

    private var interpreter: Interpreter? = null
    private var tfliteInputSize: Int = 112
    private var tfliteOutputDim: Int = 192

    val isUsingTfliteModel: Boolean
        get() = interpreter != null

    init {
        try {
            val afd = context.assets.openFd(MODEL_FILE_NAME)
            FileInputStream(afd.fileDescriptor).use { fis ->
                val mapped = fis.channel.map(
                    FileChannel.MapMode.READ_ONLY,
                    afd.startOffset,
                    afd.declaredLength
                )
                val options = Interpreter.Options().apply { setNumThreads(2) }
                val interp = Interpreter(mapped, options)
                val inShape = interp.getInputTensor(0).shape()
                val outShape = interp.getOutputTensor(0).shape()
                if (inShape.size >= 3) tfliteInputSize = inShape[1]
                if (outShape.isNotEmpty()) tfliteOutputDim = outShape.last()
                interpreter = interp
                Log.i(TAG, "Loaded TFLite model $MODEL_FILE_NAME (in=$tfliteInputSize, out=$tfliteOutputDim)")
            }
        } catch (_: Exception) {
            Log.i(TAG, "No $MODEL_FILE_NAME in assets; using built-in lightweight fallback extractor.")
            interpreter = null
        }
    }

    fun extractEmbedding(faceBitmap: Bitmap): FloatArray {
        val interp = interpreter
        if (interp != null) {
            try {
                return extractWithTflite(interp, faceBitmap)
            } catch (exc: Throwable) {
                Log.w(TAG, "TFLite inference failed; falling back to lightweight descriptor", exc)
            }
        }
        return extractFallbackDescriptor(faceBitmap)
    }

    private fun extractWithTflite(interp: Interpreter, faceBitmap: Bitmap): FloatArray {
        val scaled = Bitmap.createScaledBitmap(faceBitmap, tfliteInputSize, tfliteInputSize, true)
        val inputBuffer = ByteBuffer
            .allocateDirect(4 * tfliteInputSize * tfliteInputSize * 3)
            .order(ByteOrder.nativeOrder())

        val pixels = IntArray(tfliteInputSize * tfliteInputSize)
        scaled.getPixels(pixels, 0, tfliteInputSize, 0, 0, tfliteInputSize, tfliteInputSize)
        if (scaled !== faceBitmap) scaled.recycle()

        for (px in pixels) {
            val r = ((Color.red(px) - 127.5f) / 128.0f)
            val g = ((Color.green(px) - 127.5f) / 128.0f)
            val b = ((Color.blue(px) - 127.5f) / 128.0f)
            inputBuffer.putFloat(r)
            inputBuffer.putFloat(g)
            inputBuffer.putFloat(b)
        }
        inputBuffer.rewind()

        val output = Array(1) { FloatArray(tfliteOutputDim) }
        interp.run(inputBuffer, output)
        return l2Normalize(output[0])
    }

    /**
     * Lightweight 128-dim descriptor on the inner 70% face region (excluding passport/room
     * background) combining z-score normalized luminance and spatial gradients.
     */
    private fun extractFallbackDescriptor(faceBitmap: Bitmap): FloatArray {
        val marginX = (faceBitmap.width * 0.15f).toInt()
        val marginY = (faceBitmap.height * 0.15f).toInt()
        val innerW = (faceBitmap.width - marginX * 2).coerceAtLeast(1)
        val innerH = (faceBitmap.height - marginY * 2).coerceAtLeast(1)
        val innerCrop = if (faceBitmap.width >= 16 && faceBitmap.height >= 16) {
            Bitmap.createBitmap(faceBitmap, marginX, marginY, innerW, innerH)
        } else {
            faceBitmap
        }

        val size = 8
        val scaled = Bitmap.createScaledBitmap(innerCrop, size, size, true)
        if (innerCrop !== faceBitmap) innerCrop.recycle()

        val pixels = IntArray(size * size)
        scaled.getPixels(pixels, 0, size, 0, 0, size, size)
        if (scaled !== faceBitmap && scaled !== innerCrop) scaled.recycle()

        val luma = FloatArray(size * size)
        var sum = 0f
        for (i in pixels.indices) {
            val px = pixels[i]
            val y = 0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px)
            luma[i] = y
            sum += y
        }
        val mean = sum / luma.size
        var varSum = 0f
        for (y in luma) {
            val diff = y - mean
            varSum += diff * diff
        }
        val std = sqrt(varSum / luma.size).coerceAtLeast(1f)

        val descriptor = FloatArray(128)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val idx = y * size + x
                val normVal = (luma[idx] - mean) / std
                descriptor[idx] = normVal
                val right = (luma[y * size + minOf(x + 1, size - 1)] - mean) / std
                val down = (luma[minOf(y + 1, size - 1) * size + x] - mean) / std
                descriptor[64 + idx] = (right - normVal) + (down - normVal)
            }
        }
        return l2Normalize(descriptor)
    }

    private fun l2Normalize(vec: FloatArray): FloatArray {
        var normSq = 0f
        for (v in vec) normSq += v * v
        val norm = sqrt(normSq)
        if (norm <= 1e-6f) return vec
        val out = FloatArray(vec.size)
        for (i in vec.indices) out[i] = vec[i] / norm
        return out
    }

    fun close() {
        runCatching { interpreter?.close() }
        interpreter = null
    }

    companion object {
        private const val TAG = "FaceEmbeddingExtractor"
        private const val MODEL_FILE_NAME = "mobilefacenet.tflite"

        fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
            if (a.isEmpty() || a.size != b.size) return 0f
            var dot = 0f
            var normA = 0f
            var normB = 0f
            for (i in a.indices) {
                dot += a[i] * b[i]
                normA += a[i] * a[i]
                normB += b[i] * b[i]
            }
            val denom = sqrt(normA) * sqrt(normB)
            return if (denom <= 1e-6f) 0f else (dot / denom).coerceIn(-1f, 1f)
        }
    }
}
