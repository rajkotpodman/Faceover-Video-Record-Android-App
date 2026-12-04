package com.example.continuousrecorder.storage

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Manages continuous 5-minute (300,000 ms) video segment rotation using CameraX
 * [VideoCapture] and [MediaStoreOutputOptions].
 *
 * Each segment is saved to `Movies/ContinuousRecorder/` with a unique timestamped filename
 * (`VID_yyyyMMdd_HHmmss_partN.mp4`). When the 5-minute timer completes, the active [Recording]
 * is stopped cleanly; upon [VideoRecordEvent.Finalize], the next segment starts immediately.
 */
class VideoSegmentManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val listener: Listener
) {

    interface Listener {
        fun onSegmentStarted(partNumber: Int, fileName: String)
        fun onSegmentTimerTick(elapsedSeconds: Long, totalSeconds: Long)
        fun onSegmentFinalized(partNumber: Int, outputUri: String?, errorMessage: String?)
        fun onStorageLow(availableMb: Long)
        fun onRotationError(errorMessage: String)
        fun onRecordingStopped()
    }

    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var segmentTimerJob: Job? = null

    private var partNumber = 0
    private var isRotating = false
    private var isStopped = true

    /**
     * Begins continuous segmented recording with the given [VideoCapture] use case.
     */
    fun start(videoCapture: VideoCapture<Recorder>) {
        if (!isStopped && activeRecording != null) return

        this.videoCapture = videoCapture
        this.isStopped = false
        this.isRotating = false
        this.partNumber = 0

        startNextSegment()
    }

    /**
     * Cleanly cancels the rotation timer and stops the active [Recording].
     */
    fun stop() {
        isStopped = true
        isRotating = false
        cancelTimer()

        val recording = activeRecording
        if (recording != null) {
            recording.stop()
        } else {
            listener.onRecordingStopped()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startNextSegment() {
        if (isStopped) return
        val capture = videoCapture ?: run {
            listener.onRotationError("VideoCapture is not initialized.")
            return
        }

        val availableBytes = getAvailableStorageBytes()
        if (availableBytes < MIN_FREE_SPACE_BYTES) {
            isStopped = true
            isRotating = false
            cancelTimer()
            listener.onStorageLow(availableBytes / (1024L * 1024L))
            return
        }

        partNumber += 1
        val currentPart = partNumber
        val fileName = generateSegmentFileName(currentPart)

        try {
            val pendingRecording = createPendingRecording(capture, fileName)

            val hasAudioPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            if (hasAudioPermission) {
                pendingRecording.withAudioEnabled()
            }

            activeRecording = pendingRecording.start(ContextCompat.getMainExecutor(context)) { event ->
                handleVideoRecordEvent(event, currentPart, fileName)
            }
        } catch (exc: Exception) {
            activeRecording = null
            cancelTimer()
            listener.onRotationError(exc.localizedMessage ?: "Failed to start segment #$currentPart")
        }
    }

    private fun createPendingRecording(
        capture: VideoCapture<Recorder>,
        fileName: String
    ) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val contentValues = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(
                MediaStore.Video.Media.RELATIVE_PATH,
                "${Environment.DIRECTORY_MOVIES}/$APP_FOLDER_NAME"
            )
        }

        val mediaStoreOptions = MediaStoreOutputOptions.Builder(
            context.contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        )
            .setContentValues(contentValues)
            .build()

        capture.output.prepareRecording(context, mediaStoreOptions)
    } else {
        val outputDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
            APP_FOLDER_NAME
        ).apply { mkdirs() }

        val fileOptions = FileOutputOptions.Builder(File(outputDir, fileName)).build()
        capture.output.prepareRecording(context, fileOptions)
    }

    private fun handleVideoRecordEvent(
        event: VideoRecordEvent,
        currentPart: Int,
        fileName: String
    ) {
        when (event) {
            is VideoRecordEvent.Start -> {
                listener.onSegmentStarted(currentPart, fileName)
                startSegmentTimer()
            }

            is VideoRecordEvent.Finalize -> {
                // Always cancel timer when a segment finalizes (whether rotated, stopped, or errored)
                cancelTimer()
                activeRecording = null

                val outputUri = if (!event.hasError()) {
                    event.outputResults.outputUri.toString()
                } else {
                    null
                }
                val errorMessage = if (event.hasError()) {
                    event.cause?.localizedMessage ?: "CameraX Finalize error code ${event.error}"
                } else {
                    null
                }

                listener.onSegmentFinalized(currentPart, outputUri, errorMessage)

                when {
                    isStopped -> {
                        isRotating = false
                        listener.onRecordingStopped()
                    }
                    isRotating -> {
                        isRotating = false
                        startNextSegment()
                    }
                    event.error == VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE -> {
                        isStopped = true
                        listener.onStorageLow(getAvailableStorageBytes() / (1024L * 1024L))
                    }
                    event.hasError() -> {
                        listener.onRotationError(errorMessage ?: "Recording stopped unexpectedly.")
                    }
                }
            }
        }
    }

    private fun startSegmentTimer() {
        cancelTimer()
        val totalSeconds = SEGMENT_DURATION_MS / 1000L

        segmentTimerJob = scope.launch {
            var elapsedSeconds = 0L
            while (isActive && !isStopped) {
                listener.onSegmentTimerTick(elapsedSeconds, totalSeconds)

                if (elapsedSeconds >= totalSeconds) {
                    triggerSegmentRotation()
                    break
                }

                delay(1000L)
                elapsedSeconds += 1L
            }
        }
    }

    private fun triggerSegmentRotation() {
        if (isStopped) return
        val recording = activeRecording ?: return
        isRotating = true
        recording.stop()
    }

    private fun cancelTimer() {
        segmentTimerJob?.cancel()
        segmentTimerJob = null
    }

    private fun generateSegmentFileName(part: Int): String {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "VID_${timestamp}_part$part.mp4"
    }

    private fun getAvailableStorageBytes(): Long {
        return try {
            val targetDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
            val stat = StatFs(targetDir.path)
            stat.availableBytes
        } catch (_: Exception) {
            val stat = StatFs(context.filesDir.path)
            stat.availableBytes
        }
    }

    companion object {
        /** Duration of each recorded video segment: 5 minutes (300,000 ms). */
        const val SEGMENT_DURATION_MS: Long = 300_000L

        /** Minimum free storage required to start a new segment (50 MB). */
        const val MIN_FREE_SPACE_BYTES: Long = 50L * 1024L * 1024L

        /** Subfolder inside Movies/ where segmented videos are saved. */
        const val APP_FOLDER_NAME: String = "ContinuousRecorder"
    }
}
