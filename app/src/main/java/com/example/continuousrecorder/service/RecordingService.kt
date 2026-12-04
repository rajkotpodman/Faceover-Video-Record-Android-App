package com.example.continuousrecorder.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.example.continuousrecorder.R
import com.example.continuousrecorder.storage.VideoSegmentManager
import com.example.continuousrecorder.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Foreground [LifecycleService] that owns CameraX [ProcessCameraProvider], [VideoCapture],
 * and [VideoSegmentManager] so continuous 5-minute segmented recording survives screen lock
 * and screen-off events.
 */
class RecordingService : LifecycleService(), VideoSegmentManager.Listener {

    sealed class RecordingUiState {
        data object Idle : RecordingUiState()
        data object Initializing : RecordingUiState()
        data class Recording(
            val partNumber: Int,
            val fileName: String,
            val elapsedSeconds: Long,
            val totalSeconds: Long
        ) : RecordingUiState()

        data object Stopped : RecordingUiState()
        data class Error(val message: String) : RecordingUiState()
    }

    inner class LocalBinder : Binder() {
        fun getService(): RecordingService = this@RecordingService
    }

    private val binder = LocalBinder()

    private val _uiState = MutableStateFlow<RecordingUiState>(RecordingUiState.Idle)
    val uiState: StateFlow<RecordingUiState> = _uiState.asStateFlow()

    private lateinit var notificationManager: NotificationManager
    private lateinit var segmentManager: VideoSegmentManager

    private var cameraProvider: ProcessCameraProvider? = null
    private var previewUseCase: Preview? = null
    private var pendingSurfaceProvider: Preview.SurfaceProvider? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var isCameraInitialized = false
    private var isForegroundActive = false

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        createNotificationChannel()

        segmentManager = VideoSegmentManager(
            context = applicationContext,
            scope = lifecycleScope,
            listener = this
        )
    }

    override fun onBind(intent: Intent): IBinder {
        super.onBind(intent)
        return binder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        when (intent?.action) {
            ACTION_STOP_RECORDING -> stopRecordingAndService()
            ACTION_START_RECORDING, null -> startRecordingPipeline()
        }

        return START_STICKY
    }

    /**
     * Attaches or detaches the [MainActivity] PreviewView surface without unbinding
     * [VideoCapture], allowing recording to continue seamlessly when the screen locks.
     */
    fun attachPreviewSurfaceProvider(surfaceProvider: Preview.SurfaceProvider?) {
        pendingSurfaceProvider = surfaceProvider
        previewUseCase?.surfaceProvider = surfaceProvider
    }

    /**
     * Stops recording cleanly and shuts down the foreground service.
     */
    fun stopRecordingAndService() {
        segmentManager.stop()
        releaseWakeLock()
        cameraProvider?.unbindAll()
        isCameraInitialized = false

        if (isForegroundActive) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForegroundActive = false
        }
        _uiState.value = RecordingUiState.Stopped
        stopSelf()
    }

    private fun startRecordingPipeline() {
        if (!isForegroundActive) {
            promoteToForeground(
                title = getString(R.string.notification_title_initializing),
                text = getString(R.string.notification_text_initializing)
            )
        }

        acquireWakeLock()

        if (!isCameraInitialized) {
            _uiState.value = RecordingUiState.Initializing
            initializeCameraAndStart()
        }
    }

    private fun initializeCameraAndStart() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            try {
                val provider = cameraProviderFuture.get()
                cameraProvider = provider

                val preview = Preview.Builder()
                    .build()
                    .also { it.surfaceProvider = pendingSurfaceProvider }
                previewUseCase = preview

                val qualitySelector = QualitySelector.from(
                    Quality.FHD,
                    FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
                )
                val recorder = Recorder.Builder()
                    .setQualitySelector(qualitySelector)
                    .build()
                val videoCapture = VideoCapture.withOutput(recorder)

                provider.unbindAll()
                provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    videoCapture
                )

                isCameraInitialized = true
                segmentManager.start(videoCapture)
            } catch (exc: Exception) {
                val message = exc.localizedMessage ?: "Camera initialization failed"
                Log.e(TAG, message, exc)
                handleFatalError(message)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    // region VideoSegmentManager.Listener

    override fun onSegmentStarted(partNumber: Int, fileName: String) {
        val totalSeconds = VideoSegmentManager.SEGMENT_DURATION_MS / 1000L
        _uiState.value = RecordingUiState.Recording(
            partNumber = partNumber,
            fileName = fileName,
            elapsedSeconds = 0L,
            totalSeconds = totalSeconds
        )
        updateNotification(
            title = getString(R.string.notification_title_recording, partNumber),
            text = getString(R.string.notification_text_elapsed, "00:00", "05:00")
        )
    }

    override fun onSegmentTimerTick(elapsedSeconds: Long, totalSeconds: Long) {
        val current = _uiState.value
        val partNumber = if (current is RecordingUiState.Recording) current.partNumber else 1
        val fileName = if (current is RecordingUiState.Recording) current.fileName else ""

        _uiState.value = RecordingUiState.Recording(
            partNumber = partNumber,
            fileName = fileName,
            elapsedSeconds = elapsedSeconds,
            totalSeconds = totalSeconds
        )

        updateNotification(
            title = getString(R.string.notification_title_recording, partNumber),
            text = getString(
                R.string.notification_text_elapsed,
                formatDuration(elapsedSeconds),
                formatDuration(totalSeconds)
            )
        )
    }

    override fun onSegmentFinalized(partNumber: Int, outputUri: String?, errorMessage: String?) {
        if (errorMessage != null) {
            Log.e(TAG, "Segment #$partNumber finalized with error: $errorMessage")
        } else {
            Log.i(TAG, "Segment #$partNumber saved: $outputUri")
        }
    }

    override fun onStorageLow(availableMb: Long) {
        val message = getString(R.string.error_storage_low, availableMb)
        Log.w(TAG, message)
        handleFatalError(message)
    }

    override fun onRotationError(errorMessage: String) {
        Log.e(TAG, "Rotation error: $errorMessage")
        handleFatalError(errorMessage)
    }

    override fun onRecordingStopped() {
        _uiState.value = RecordingUiState.Stopped
    }

    // endregion

    private fun handleFatalError(message: String) {
        _uiState.value = RecordingUiState.Error(message)
        releaseWakeLock()
        cameraProvider?.unbindAll()
        isCameraInitialized = false

        if (isForegroundActive) {
            stopForeground(STOP_FOREGROUND_DETACH)
            isForegroundActive = false
        }

        val errorNotification = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(getString(R.string.notification_title_error))
            .setContentText(message)
            .setContentIntent(createOpenAppIntent())
            .setAutoCancel(true)
            .build()

        notificationManager.notify(NOTIFICATION_ID, errorNotification)
        stopSelf()
    }

    private fun promoteToForeground(title: String, text: String) {
        val notification = buildOngoingNotification(title, text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        isForegroundActive = true
    }

    private fun updateNotification(title: String, text: String) {
        if (!isForegroundActive) return
        notificationManager.notify(NOTIFICATION_ID, buildOngoingNotification(title, text))
    }

    private fun buildOngoingNotification(title: String, text: String): Notification {
        val stopIntent = Intent(this, RecordingService::class.java).apply {
            action = ACTION_STOP_RECORDING
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(createOpenAppIntent())
            .addAction(
                android.R.drawable.ic_media_pause,
                getString(R.string.action_stop_recording),
                stopPendingIntent
            )
            .build()
    }

    private fun createOpenAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            REQUEST_CODE_OPEN_APP,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_description)
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "ContinuousRecorder::RecordingWakeLock"
        ).apply {
            setReferenceCounted(false)
            acquire(WAKE_LOCK_TIMEOUT_MS)
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
            // Ignore if already released
        } finally {
            wakeLock = null
        }
    }

    private fun formatDuration(totalSeconds: Long): String {
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    override fun onDestroy() {
        segmentManager.stop()
        releaseWakeLock()
        cameraProvider?.unbindAll()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "RecordingService"
        private const val WAKE_LOCK_TIMEOUT_MS = 6 * 60 * 60 * 1000L // 6 hours safety cap

        const val NOTIFICATION_CHANNEL_ID = "continuous_recording_channel"
        const val NOTIFICATION_ID = 1001

        private const val REQUEST_CODE_OPEN_APP = 100
        private const val REQUEST_CODE_STOP = 101

        const val ACTION_START_RECORDING = "com.example.continuousrecorder.action.START"
        const val ACTION_STOP_RECORDING = "com.example.continuousrecorder.action.STOP"
    }
}
