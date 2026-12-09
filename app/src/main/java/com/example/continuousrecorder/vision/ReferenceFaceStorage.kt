package com.example.continuousrecorder.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.media.ExifInterface
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Persists the enrolled reference face thumbnail (feathered oval PNG) and its
 * normalized embedding vector locally inside `filesDir/reference_face/`.
 */
object ReferenceFaceStorage {

    private const val DIR_NAME = "reference_face"
    private const val FACE_IMAGE_FILE = "reference_face.png"
    private const val EMBEDDING_FILE = "reference_embedding.bin"

    sealed class EnrollResult {
        data class Success(val previewBitmap: Bitmap, val usedTflite: Boolean) : EnrollResult()
        data class Failure(val reason: String) : EnrollResult()
    }

    fun hasReferenceFace(context: Context): Boolean {
        return try {
            val dir = File(context.filesDir, DIR_NAME)
            val img = File(dir, FACE_IMAGE_FILE)
            val emb = File(dir, EMBEDDING_FILE)
            img.exists() && img.length() > 0L && emb.exists() && emb.length() > 4L
        } catch (_: Throwable) {
            false
        }
    }

    fun loadReferenceBitmap(context: Context): Bitmap? {
        val file = File(File(context.filesDir, DIR_NAME), FACE_IMAGE_FILE)
        if (!file.exists() || file.length() <= 0L) return null
        return try {
            val bmp = BitmapFactory.decodeFile(file.absolutePath)
            if (bmp != null && bmp.width > 0 && bmp.height > 0 && !bmp.isRecycled) {
                bmp
            } else {
                bmp?.recycle()
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun loadReferenceEmbedding(context: Context): FloatArray? {
        val file = File(File(context.filesDir, DIR_NAME), EMBEDDING_FILE)
        if (!file.exists() || file.length() <= 4L) return null
        return try {
            DataInputStream(FileInputStream(file)).use { dis ->
                val count = dis.readInt()
                if (count <= 0 || count > 4096) return null
                FloatArray(count) { dis.readFloat() }
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun clear(context: Context) {
        val dir = File(context.filesDir, DIR_NAME)
        File(dir, FACE_IMAGE_FILE).delete()
        File(dir, EMBEDDING_FILE).delete()
    }

    suspend fun enrollFromUri(context: Context, uri: Uri): EnrollResult =
        withContext(Dispatchers.IO) {
            val extractor = FaceEmbeddingExtractor(context)
            val detector = FaceDetection.getClient(
                FaceDetectorOptions.Builder()
                    .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                    .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
                    .build()
            )

            try {
                val bitmap = decodeSampledBitmap(context, uri, maxDim = 1024)
                    ?: return@withContext EnrollResult.Failure("Could not decode selected image.")

                val inputImage = InputImage.fromBitmap(bitmap, 0)
                val faces = Tasks.await(detector.process(inputImage))
                val primaryFace = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
                    ?: run {
                        android.util.Log.w(
                            "ReferenceFaceStorage",
                            "No face detected in selected reference photo: $uri"
                        )
                        return@withContext EnrollResult.Failure(
                            "No face detected in the selected photo. Please choose a clear, front-facing photo."
                        )
                    }

                val alignedCrop = cropAndAlignFace(
                    source = bitmap,
                    boundingBox = primaryFace.boundingBox,
                    rollDegrees = primaryFace.headEulerAngleZ
                )
                val embedding = extractor.extractEmbedding(alignedCrop)
                val feathered = createFeatheredOvalFace(alignedCrop)

                val dir = File(context.filesDir, DIR_NAME).apply { mkdirs() }
                FileOutputStream(File(dir, FACE_IMAGE_FILE)).use { fos ->
                    feathered.compress(Bitmap.CompressFormat.PNG, 95, fos)
                }
                DataOutputStream(FileOutputStream(File(dir, EMBEDDING_FILE))).use { dos ->
                    dos.writeInt(embedding.size)
                    for (v in embedding) dos.writeFloat(v)
                }

                if (alignedCrop !== bitmap) alignedCrop.recycle()
                bitmap.recycle()

                EnrollResult.Success(feathered, extractor.isUsingTfliteModel)
            } catch (oom: OutOfMemoryError) {
                EnrollResult.Failure("Image too large to process safely.")
            } catch (exc: Exception) {
                EnrollResult.Failure(exc.localizedMessage ?: "Failed to enroll reference face.")
            } finally {
                runCatching { detector.close() }
                extractor.close()
            }
        }

    private fun decodeSampledBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        }
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null

        var sample = 1
        while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        val exifRotation = readExifRotationDegrees(context, uri)
        if (exifRotation == 0) return raw

        val matrix = Matrix().apply { postRotate(exifRotation.toFloat()) }
        val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (rotated !== raw) raw.recycle()
        return rotated
    }

    private fun readExifRotationDegrees(context: Context, uri: Uri): Int {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                when (exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        } catch (_: Exception) {
            0
        }
    }

    private fun cropAndAlignFace(source: Bitmap, boundingBox: Rect, rollDegrees: Float): Bitmap {
        val padX = (boundingBox.width() * 0.1f).toInt()
        val padY = (boundingBox.height() * 0.1f).toInt()
        val left = (boundingBox.left - padX).coerceIn(0, source.width - 1)
        val top = (boundingBox.top - padY).coerceIn(0, source.height - 1)
        val right = (boundingBox.right + padX).coerceIn(left + 1, source.width)
        val bottom = (boundingBox.bottom + padY).coerceIn(top + 1, source.height)

        val cropped = Bitmap.createBitmap(source, left, top, right - left, bottom - top)
        if (kotlin.math.abs(rollDegrees) < 2f) {
            return Bitmap.createScaledBitmap(cropped, 224, 224, true).also {
                if (it !== cropped) cropped.recycle()
            }
        }

        val matrix = Matrix().apply { postRotate(-rollDegrees) }
        val rotated = Bitmap.createBitmap(cropped, 0, 0, cropped.width, cropped.height, matrix, true)
        if (rotated !== cropped) cropped.recycle()
        return Bitmap.createScaledBitmap(rotated, 224, 224, true).also {
            if (it !== rotated) rotated.recycle()
        }
    }

    private fun createFeatheredOvalFace(faceBitmap: Bitmap): Bitmap {
        val size = 224
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        val rect = RectF(0f, 0f, size.toFloat(), size.toFloat())
        canvas.drawBitmap(faceBitmap, null, rect, paint)

        // Smooth feathered elliptical alpha mask so overlaid face blends seamlessly without edges
        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            shader = RadialGradient(
                size / 2f,
                size / 2f,
                size * 0.48f,
                intArrayOf(
                    0xFFFFFFFF.toInt(),
                    0xF2FFFFFF.toInt(),
                    0x80FFFFFF.toInt(),
                    0x00FFFFFF
                ),
                floatArrayOf(0f, 0.45f, 0.74f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawOval(rect, maskPaint)
        return output
    }
}
