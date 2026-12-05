package com.example.continuousrecorder.audio

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Environment
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Handles Android 10+ (API 29+) internal device audio capture using
 * [AudioPlaybackCaptureConfiguration] and [MediaProjection].
 *
 * Apps that opt out via `android:allowAudioPlaybackCapture="false"` (e.g., DRM media players)
 * produce zeroed/silent PCM samples; this manager detects sustained silence and reports
 * clear status messages without crashing.
 */
class DeviceAudioCaptureManager(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private var mediaProjection: MediaProjection? = null
    private var audioRecord: AudioRecord? = null
    private var captureJob: Job? = null

    fun isCapturing(): Boolean = captureJob?.isActive == true

    @RequiresApi(Build.VERSION_CODES.Q)
    @SuppressLint("MissingPermission")
    fun startCapture(
        resultCode: Int,
        resultData: Intent,
        onStatusNotice: (String) -> Unit
    ): Boolean {
        stopCapture()

        return try {
            val projectionManager =
                context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = projectionManager.getMediaProjection(resultCode, resultData)
            if (projection == null) {
                onStatusNotice("Device sound unavailable: MediaProjection returned null.")
                return false
            }
            mediaProjection = projection

            val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            val sampleRate = 44100
            val channelConfig = AudioFormat.CHANNEL_IN_MONO
            val audioFormat = AudioFormat.ENCODING_PCM_16BIT
            val minBufferSize = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
            val bufferSize = maxOf(minBufferSize, 4096)

            val record = AudioRecord.Builder()
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(audioFormat)
                        .setSampleRate(sampleRate)
                        .setChannelMask(channelConfig)
                        .build()
                )
                .setBufferSizeInBytes(bufferSize)
                .setAudioPlaybackCaptureConfig(config)
                .build()

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                projection.stop()
                mediaProjection = null
                onStatusNotice("Device sound initialization failed; recording video silently.")
                return false
            }

            audioRecord = record
            record.startRecording()

            val outputFile = createCompanionAudioFile()
            captureJob = scope.launch(Dispatchers.IO) {
                val buffer = ByteArray(bufferSize)
                var silentReads = 0
                var warnedBlocked = false

                FileOutputStream(outputFile).use { fos ->
                    while (isActive && record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        val read = record.read(buffer, 0, buffer.size)
                        if (read > 0) {
                            fos.write(buffer, 0, read)
                            val hasSignal = buffer.take(read).any { it.toInt() != 0 }
                            if (!hasSignal) {
                                silentReads++
                                if (!warnedBlocked && silentReads > 150) {
                                    warnedBlocked = true
                                    onStatusNotice(
                                        "Device audio is silent (active app may block playback capture)."
                                    )
                                }
                            } else {
                                silentReads = 0
                            }
                        }
                    }
                }
            }
            true
        } catch (exc: Exception) {
            Log.w(TAG, "Device audio capture failed", exc)
            stopCapture()
            onStatusNotice("Device sound unavailable (${exc.localizedMessage}); recording silently.")
            false
        }
    }

    fun stopCapture() {
        captureJob?.cancel()
        captureJob = null

        try {
            audioRecord?.apply {
                if (recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    stop()
                }
                release()
            }
        } catch (_: Exception) {
        } finally {
            audioRecord = null
        }

        try {
            mediaProjection?.stop()
        } catch (_: Exception) {
        } finally {
            mediaProjection = null
        }
    }

    private fun createCompanionAudioFile(): File {
        val dir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_MOVIES),
            "DeviceAudio"
        ).apply { mkdirs() }
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return File(dir, "DEV_AUDIO_$ts.pcm")
    }

    companion object {
        private const val TAG = "DeviceAudioCapture"
    }
}
