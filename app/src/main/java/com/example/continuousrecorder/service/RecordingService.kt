package com.example.continuousrecorder.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import android.util.Range
import androidx.camera.core.Camera
import androidx.camera.core.CameraEffect
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.CompositionSettings
import androidx.camera.core.ConcurrentCamera.SingleCameraConfig
import androidx.camera.core.DynamicRange
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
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
import com.example.continuousrecorder.audio.DeviceAudioCaptureManager
import com.example.continuousrecorder.settings.AudioSourceOption
import com.example.continuousrecorder.settings.CameraFilter
import com.example.continuousrecorder.settings.CameraMode
import com.example.continuousrecorder.settings.RecordingSettings
import com.example.continuousrecorder.settings.SettingsRepository
import com.example.continuousrecorder.settings.VideoCodecOption
import com.example.continuousrecorder.settings.VideoQuality
import com.example.continuousrecorder.storage.VideoSegmentManager
import com.example.continuousrecorder.ui.MainActivity
import com.example.continuousrecorder.vision.DetectedFace
import com.example.continuousrecorder.vision.ExpressionFaceResult
import com.example.continuousrecorder.vision.FaceDetectionResult
import com.example.continuousrecorder.vision.FaceEmbeddingExtractor
import com.example.continuousrecorder.vision.GlColorFilterProcessor
import com.example.continuousrecorder.vision.MediaPipeFaceLandmarkerProcessor
import com.example.continuousrecorder.vision.PoseDetectionResult
import com.example.continuousrecorder.vision.ReferenceFaceStorage
import com.example.continuousrecorder.vision.VisionAnalyzer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Foreground [LifecycleService] that owns CameraX [ProcessCameraProvider], [VideoCapture],
 * [VideoSegmentManager], and optional low-storage alarm playback.
 *
 * Applies selected resolution, FPS, and codec with automatic capability-based fallback
 * and exposes the actual active configuration to the UI and logs.
 */
class RecordingService : LifecycleService(), VideoSegmentManager.Listener {

    sealed class RecordingUiState {
        data object Idle : RecordingUiState()
        data object Initializing : RecordingUiState()
        data class Recording(
            val partNumber: Int,
            val fileName: String,
            val elapsedSeconds: Long,
            val totalSeconds: Long?,
            val cameraMode: CameraMode,
            val isDualCameraActive: Boolean,
            val activeConfigSummary: String,
            val statusNotice: String? = null
        ) : RecordingUiState()

        data object Stopped : RecordingUiState()
        data class Error(
            val message: String,
            val isAlarmPlaying: Boolean = false
        ) : RecordingUiState()
    }

    data class ZoomUiState(
        val currentRatio: Float = 1.0f,
        val minRatio: Float = 1.0f,
        val maxRatio: Float = 1.0f
    ) {
        val isSupported: Boolean get() = maxRatio > minRatio
    }

    inner class LocalBinder : Binder() {
        fun getService(): RecordingService = this@RecordingService
    }

    private val binder = LocalBinder()

    private val _uiState = MutableStateFlow<RecordingUiState>(RecordingUiState.Idle)
    val uiState: StateFlow<RecordingUiState> = _uiState.asStateFlow()

    /** Single source of truth for whether CameraX Recording is actively running. */
    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _zoomState = MutableStateFlow(ZoomUiState())
    val zoomState: StateFlow<ZoomUiState> = _zoomState.asStateFlow()

    /** Null when Face Detection is disabled; 0..N when ImageAnalysis is active. */
    private val _faceCount = MutableStateFlow<Int?>(null)
    val faceCount: StateFlow<Int?> = _faceCount.asStateFlow()

    /** Latest detected face bounding boxes & landmarks for [com.example.continuousrecorder.vision.FaceOverlayView]. */
    private val _faceDetections = MutableStateFlow<FaceDetectionResult?>(null)
    val faceDetections: StateFlow<FaceDetectionResult?> = _faceDetections.asStateFlow()

    /** Null when Pose Detection is disabled; true/false when Pose ImageAnalysis is active. */
    private val _bodyDetected = MutableStateFlow<Boolean?>(null)
    val bodyDetected: StateFlow<Boolean?> = _bodyDetected.asStateFlow()

    /** Latest detected skeleton pose for [com.example.continuousrecorder.vision.PoseOverlayView]. */
    private val _poseDetections = MutableStateFlow<PoseDetectionResult?>(null)
    val poseDetections: StateFlow<PoseDetectionResult?> = _poseDetections.asStateFlow()

    /** Latest MediaPipe 478-landmark + blendshape + head pose result. */
    private val _expressionResult = MutableStateFlow<ExpressionFaceResult?>(null)
    val expressionResult: StateFlow<ExpressionFaceResult?> = _expressionResult.asStateFlow()

    data class FilterUiState(
        val filter: CameraFilter = CameraFilter.NONE,
        val isPreviewOnlyFallback: Boolean = false,
        val isGlOverlayActive: Boolean = false
    )

    private val _filterState = MutableStateFlow(FilterUiState())
    val filterState: StateFlow<FilterUiState> = _filterState.asStateFlow()

    private lateinit var notificationManager: NotificationManager
    private lateinit var segmentManager: VideoSegmentManager
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var deviceAudioCaptureManager: DeviceAudioCaptureManager

    private var mediaProjectionResultCode: Int? = null
    private var mediaProjectionData: Intent? = null
    private var mediaProjectionDeclined: Boolean = false

    private var cameraProvider: ProcessCameraProvider? = null
    private var primaryPreview: Preview? = null
    private var primarySurfaceProvider: Preview.SurfaceProvider? = null
    private var primaryCamera: Camera? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var alarmPlayer: MediaPlayer? = null
    private var visionAnalysisExecutor: ExecutorService? = null
    private var activeVisionAnalyzer: VisionAnalyzer? = null
    private var activeMediaPipeProcessor: MediaPipeFaceLandmarkerProcessor? = null
    private var activeEmbeddingExtractor: FaceEmbeddingExtractor? = null
    private var activeFilterProcessor: GlColorFilterProcessor? = null

    private var isCameraInitialized = false
    private var isForegroundActive = false
    private var isDualCameraActive = false
    private var isVisionPaused = false
    private var userExplicitlyStopped = false
    private var activeConfigSummary: String = ""
    private var activeStatusNotice: String? = null
    private var noticeDismissJob: Job? = null
    private var currentSettings: RecordingSettings = RecordingSettings()

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        settingsRepository = SettingsRepository.getInstance(applicationContext)
        currentSettings = settingsRepository.current()
        deviceAudioCaptureManager = DeviceAudioCaptureManager(applicationContext, lifecycleScope)
        createNotificationChannels()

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
            ACTION_DISMISS_ALARM -> dismissLowStorageAlarm()
            ACTION_RESET_ZOOM -> resetZoom()
            ACTION_APPLY_SETTINGS -> applyUpdatedSettings()
            ACTION_START_RECORDING, null -> startRecordingPipeline()
        }

        return START_STICKY
    }

    /**
     * Attaches or detaches the [Preview.SurfaceProvider] without unbinding [VideoCapture],
     * so recording continues seamlessly when the screen locks.
     */
    fun attachPreviewSurfaceProvider(primary: Preview.SurfaceProvider?) {
        primarySurfaceProvider = primary
        primaryPreview?.surfaceProvider = primary

        if (primary != null && !isCameraInitialized) {
            // Ensure live viewfinder is always visible even when recording is stopped
            currentSettings = settingsRepository.current()
            initializeCameraAndStart(
                settings = currentSettings,
                retryOnTransientError = true,
                startRecordingAfterBind = !userExplicitlyStopped
            )
        } else if (primary == null && !_isRecording.value && !isForegroundActive) {
            releaseVisionDetection()
            releaseFilterProcessor()
            disableTorchSafely()
            cameraProvider?.unbindAll()
            isCameraInitialized = false
            stopSelf()
        }
    }

    /**
     * Pauses or resumes ML Kit face/pose inference when [MainActivity] is backgrounded/locked
     * to save CPU, battery, and thermal headroom without interrupting [VideoCapture].
     */
    fun setVisionAnalysisPaused(paused: Boolean) {
        isVisionPaused = paused
        activeVisionAnalyzer?.setPaused(paused)
        activeMediaPipeProcessor?.setPaused(paused)
        if (paused) {
            activeFilterProcessor?.updateDetectedFaces(emptyList())
            _faceDetections.value = null
            _poseDetections.value = null
            _expressionResult.value = null
        }
    }

    fun setZoomRatio(requestedRatio: Float) {
        val state = _zoomState.value
        val clamped = requestedRatio.coerceIn(state.minRatio, state.maxRatio)
        primaryCamera?.cameraControl?.setZoomRatio(clamped)
    }

    fun resetZoom() {
        val state = _zoomState.value
        val target = 1.0f.coerceIn(state.minRatio, state.maxRatio)
        primaryCamera?.cameraControl?.setZoomRatio(target)
    }

    /**
     * Toggles the back camera torch live without interrupting the active recording segment.
     */
    fun setLiveTorchEnabled(enabled: Boolean) {
        val settings = settingsRepository.current()
        if (settings.cameraMode == CameraMode.FRONT) return
        val cam = primaryCamera ?: return
        if (cam.cameraInfo.lensFacing == CameraSelector.LENS_FACING_BACK &&
            cam.cameraInfo.hasFlashUnit()
        ) {
            cam.cameraControl.enableTorch(enabled)
        }
    }

    /**
     * Updates the active color filter. If [GlColorFilterProcessor] is already bound, updates
     * the shader matrix live without interrupting recording; otherwise rebinds if needed.
     */
    fun setLiveFilter(filter: CameraFilter) {
        currentSettings = settingsRepository.current()
        val processor = activeFilterProcessor
        if (processor != null) {
            processor.activeFilter = filter
            _filterState.value = FilterUiState(filter, isPreviewOnlyFallback = false)
            return
        }

        if (isDualCameraActive || _filterState.value.isPreviewOnlyFallback) {
            _filterState.value = FilterUiState(filter, isPreviewOnlyFallback = filter != CameraFilter.NONE)
            return
        }

        if (isCameraInitialized && filter != CameraFilter.NONE) {
            applyUpdatedSettings()
        } else {
            _filterState.value = FilterUiState(filter, isPreviewOnlyFallback = false)
        }
    }

    fun onMediaProjectionResult(resultCode: Int, data: Intent?) {
        mediaProjectionResultCode = resultCode
        mediaProjectionData = data
        mediaProjectionDeclined = false
        if (currentSettings.audioSource == AudioSourceOption.DEVICE && isCameraInitialized) {
            startDeviceAudioIfConfigured(currentSettings)
        }
    }

    fun onMediaProjectionDeclined() {
        mediaProjectionResultCode = null
        mediaProjectionData = null
        mediaProjectionDeclined = true
        setTransientStatusNotice(getString(R.string.notice_device_audio_declined))
    }

    fun clearStatusNotice() {
        noticeDismissJob?.cancel()
        noticeDismissJob = null
        activeStatusNotice = null
        val current = _uiState.value
        if (current is RecordingUiState.Recording && current.statusNotice != null) {
            _uiState.value = current.copy(statusNotice = null)
        }
    }

    private fun setTransientStatusNotice(notice: String?) {
        noticeDismissJob?.cancel()
        noticeDismissJob = null
        activeStatusNotice = notice

        val current = _uiState.value
        if (current is RecordingUiState.Recording) {
            _uiState.value = current.copy(statusNotice = notice)
        }

        if (!notice.isNullOrBlank()) {
            noticeDismissJob = lifecycleScope.launch {
                delay(NOTICE_AUTO_DISMISS_MS)
                clearStatusNotice()
            }
        }
    }

    private fun appendStatusNotice(extra: String) {
        val combined = listOfNotNull(activeStatusNotice, extra)
            .distinct()
            .joinToString(" • ")
        setTransientStatusNotice(combined)
    }

    fun dismissLowStorageAlarm() {
        stopAlarmPlayer()
        val current = _uiState.value
        if (current is RecordingUiState.Error && current.isAlarmPlaying) {
            _uiState.value = current.copy(isAlarmPlaying = false)
        }
        notificationManager.cancel(ALARM_NOTIFICATION_ID)
    }

    /**
     * Stops recording cleanly and shuts down the foreground service.
     */
    private var activeVideoCapture: VideoCapture<Recorder>? = null

    fun stopRecordingAndService() {
        userExplicitlyStopped = true
        _isRecording.value = false
        noticeDismissJob?.cancel()
        noticeDismissJob = null
        stopAlarmPlayer()
        deviceAudioCaptureManager.stopCapture()
        segmentManager.stop()
        releaseWakeLock()
        activeConfigSummary = ""
        activeStatusNotice = null

        if (isForegroundActive) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForegroundActive = false
        }
        _uiState.value = RecordingUiState.Stopped

        // Keep live Preview (+ Vision/Filters) bound while MainActivity is still visible
        if (primarySurfaceProvider == null) {
            releaseVisionDetection()
            releaseFilterProcessor()
            disableTorchSafely()
            cameraProvider?.unbindAll()
            activeVideoCapture = null
            isCameraInitialized = false
            isDualCameraActive = false
            _zoomState.value = ZoomUiState()
            stopSelf()
        }
    }

    private fun applyUpdatedSettings() {
        val updated = settingsRepository.current()
        currentSettings = updated
        clearStatusNotice()

        val shouldRecord = !userExplicitlyStopped || _isRecording.value
        segmentManager.stop()
        deviceAudioCaptureManager.stopCapture()
        releaseVisionDetection()
        releaseFilterProcessor()
        disableTorchSafely()
        cameraProvider?.unbindAll()
        activeVideoCapture = null
        isCameraInitialized = false
        isDualCameraActive = false
        _isRecording.value = false
        _zoomState.value = ZoomUiState()
        activeConfigSummary = ""

        if (shouldRecord) {
            startRecordingPipeline()
        } else if (primarySurfaceProvider != null) {
            initializeCameraAndStart(
                settings = updated,
                retryOnTransientError = true,
                startRecordingAfterBind = false
            )
        }
    }

    private fun startRecordingPipeline() {
        userExplicitlyStopped = false
        currentSettings = settingsRepository.current()
        dismissLowStorageAlarm()

        if (!isForegroundActive) {
            promoteToForeground(
                title = getString(R.string.notification_title_initializing),
                text = getString(R.string.notification_text_initializing)
            )
        }

        acquireWakeLock()

        val boundCapture = activeVideoCapture
        if (isCameraInitialized && boundCapture != null && !_isRecording.value) {
            startDeviceAudioIfConfigured(currentSettings)
            segmentManager.start(
                videoCapture = boundCapture,
                segmentDurationMs = currentSettings.segmentInterval.durationMs,
                audioSource = currentSettings.audioSource
            )
        } else if (!isCameraInitialized) {
            _isRecording.value = false
            _uiState.value = RecordingUiState.Initializing
            initializeCameraAndStart(
                settings = currentSettings,
                retryOnTransientError = true,
                startRecordingAfterBind = true
            )
        }
    }

    private fun initializeCameraAndStart(
        settings: RecordingSettings,
        retryOnTransientError: Boolean,
        startRecordingAfterBind: Boolean = true
    ) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            try {
                val provider = cameraProviderFuture.get()
                cameraProvider = provider

                val pPreview = Preview.Builder().build().also {
                    it.surfaceProvider = primarySurfaceProvider
                }
                primaryPreview = pPreview

                provider.unbindAll()
                isDualCameraActive = false
                clearStatusNotice()

                val notices = mutableListOf<String>()
                var bindResult: BindResult? = null

                if (settings.cameraMode.isDual) {
                    bindResult = tryBindDualConcurrentCameras(provider, settings, pPreview)
                    if (bindResult != null) {
                        isDualCameraActive = true
                        notices.addAll(bindResult.notices)
                    } else {
                        val fallbackLabel = if (
                            settings.cameraMode == CameraMode.DUAL_BACK_SMALL_FRONT_LARGE
                        ) {
                            "Front Camera"
                        } else {
                            "Back Camera"
                        }
                        notices.add(getString(R.string.notice_dual_fallback, fallbackLabel))
                    }
                }

                if (bindResult == null) {
                    val singleLensFacing = if (
                        settings.cameraMode == CameraMode.FRONT ||
                        settings.cameraMode == CameraMode.DUAL_BACK_SMALL_FRONT_LARGE
                    ) {
                        CameraSelector.LENS_FACING_FRONT
                    } else {
                        CameraSelector.LENS_FACING_BACK
                    }

                    bindResult = bindSingleCamera(
                        provider = provider,
                        settings = settings,
                        lensFacing = singleLensFacing,
                        preview = pPreview
                    )
                    notices.addAll(bindResult.notices)
                }

                // Re-assert preview surface provider after binding so returning from Settings
                // never leaves a black viewfinder.
                pPreview.surfaceProvider = primarySurfaceProvider

                activeConfigSummary = bindResult.activeSummary
                val combinedNotice = notices.takeIf { it.isNotEmpty() }?.joinToString(" • ")
                setTransientStatusNotice(combinedNotice)

                Log.i(
                    TAG,
                    "Active Recorder Config -> $activeConfigSummary | mode=${settings.cameraMode} | " +
                        "dual=$isDualCameraActive | notice=$activeStatusNotice"
                )

                isCameraInitialized = true
                activeVideoCapture = bindResult.videoCapture
                observePrimaryCameraZoom()
                if (startRecordingAfterBind) {
                    startDeviceAudioIfConfigured(settings)
                    segmentManager.start(
                        videoCapture = bindResult.videoCapture,
                        segmentDurationMs = settings.segmentInterval.durationMs,
                        audioSource = settings.audioSource
                    )
                } else {
                    _uiState.value = RecordingUiState.Stopped
                }
            } catch (exc: Exception) {
                if (retryOnTransientError && !userExplicitlyStopped) {
                    Log.w(TAG, "Transient camera bind error; retrying shortly...", exc)
                    lifecycleScope.launch {
                        delay(350L)
                        if (!isCameraInitialized) {
                            initializeCameraAndStart(
                                settings = settings,
                                retryOnTransientError = false,
                                startRecordingAfterBind = startRecordingAfterBind
                            )
                        }
                    }
                } else {
                    val message = exc.localizedMessage ?: "Camera initialization failed"
                    Log.e(TAG, message, exc)
                    handleFatalError(message, triggerAlarm = false)
                }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private data class BindResult(
        val videoCapture: VideoCapture<Recorder>,
        val activeSummary: String,
        val notices: List<String>
    )

    private fun bindSingleCamera(
        provider: ProcessCameraProvider,
        settings: RecordingSettings,
        lensFacing: Int,
        preview: Preview
    ): BindResult {
        val selector = resolveAvailableCameraSelector(provider, lensFacing)
        val cameraInfo = provider.availableCameraInfos.firstOrNull {
            it.lensFacing == lensFacing
        } ?: provider.availableCameraInfos.first()

        val notices = mutableListOf<String>()

        val (resolvedQuality, qualityNotice) = resolveSupportedQuality(
            cameraInfos = listOf(cameraInfo),
            requested = settings.videoQuality
        )
        qualityNotice?.let { notices.add(it) }

        val (resolvedFpsRange, resolvedFpsValue, fpsNotice) = resolveSupportedFps(
            cameraInfos = listOf(cameraInfo),
            requestedFps = settings.fps.fps,
            isDualMode = false
        )
        fpsNotice?.let { notices.add(it) }

        val (activeCodecLabel, codecNotice) = resolveActiveCodec(
            cameraInfo = cameraInfo,
            resolvedQuality = resolvedQuality,
            requestedCodec = settings.codec
        )
        codecNotice?.let { notices.add(it) }

        val qualitySelector = QualitySelector.from(
            resolvedQuality,
            FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
        )
        val recorder = Recorder.Builder()
            .setQualitySelector(qualitySelector)
            .build()
        val videoCapture = VideoCapture.Builder(recorder)
            .setTargetFrameRate(resolvedFpsRange)
            .build()

        val needFaceAnalysis = settings.faceDetectionEnabled ||
            (settings.faceMatchEnabled && ReferenceFaceStorage.hasReferenceFace(this))
        val imageAnalysis = if (settings.expressionFaceModeEnabled) {
            buildExpressionOrFallbackImageAnalysis(
                isFrontCamera = cameraInfo.lensFacing == CameraSelector.LENS_FACING_FRONT,
                settings = settings,
                notices = notices
            )
        } else if (needFaceAnalysis || settings.bodyDetectionEnabled) {
            buildVisionImageAnalysis(
                isFrontCamera = cameraInfo.lensFacing == CameraSelector.LENS_FACING_FRONT,
                enableFace = needFaceAnalysis,
                enablePose = settings.bodyDetectionEnabled,
                enableFaceMatch = settings.faceMatchEnabled,
                matchThreshold = settings.faceMatchThreshold
            )
        } else {
            releaseVisionDetection()
            null
        }

        val requestedFilter = CameraFilter.fromId(settings.selectedFilter)
        val refBitmapForGl = if (
            settings.faceMatchEnabled &&
            settings.faceMatchOverlayEnabled &&
            ReferenceFaceStorage.hasReferenceFace(this)
        ) {
            ReferenceFaceStorage.loadReferenceBitmap(applicationContext)
        } else {
            null
        }
        val needFaceOverlayGl = refBitmapForGl != null
        val needGlEffect = requestedFilter != CameraFilter.NONE || needFaceOverlayGl
        releaseFilterProcessor()

        if (needGlEffect) {
            try {
                val processor = GlColorFilterProcessor(requestedFilter) { _ ->
                    lifecycleScope.launch {
                        if (!_filterState.value.isPreviewOnlyFallback) {
                            fallbackToNoEffectFromGlError(
                                provider = provider,
                                selector = selector,
                                preview = preview,
                                videoCapture = videoCapture,
                                imageAnalysis = imageAnalysis,
                                requestedFilter = requestedFilter,
                                wasFaceOverlay = needFaceOverlayGl
                            )
                        }
                    }
                }
                if (needFaceOverlayGl && refBitmapForGl != null) {
                    processor.configureFaceOverlay(
                        bitmap = refBitmapForGl,
                        enabled = true,
                        alwaysOverlayOnAnyFace = settings.alwaysOverlayOnAnyFace
                    )
                }
                activeFilterProcessor = processor
                val effect = processor.createCameraEffect(
                    CameraEffect.PREVIEW or CameraEffect.VIDEO_CAPTURE
                )
                val group = UseCaseGroup.Builder()
                    .addUseCase(preview)
                    .addUseCase(videoCapture)
                    .apply { imageAnalysis?.let { addUseCase(it) } }
                    .addEffect(effect)
                    .build()

                primaryCamera = provider.bindToLifecycle(this, selector, group)
                _filterState.value = FilterUiState(
                    filter = requestedFilter,
                    isPreviewOnlyFallback = false,
                    isGlOverlayActive = needFaceOverlayGl
                )
            } catch (exc: Exception) {
                Log.w(TAG, "CameraEffect binding failed; falling back to preview-only", exc)
                releaseFilterProcessor()
                provider.unbindAll()
                primaryCamera = bindSingleUseCasesWithoutEffect(
                    provider, selector, preview, videoCapture, imageAnalysis, notices
                )
                _filterState.value = FilterUiState(
                    filter = requestedFilter,
                    isPreviewOnlyFallback = true,
                    isGlOverlayActive = false
                )
                notices.add(
                    getString(
                        if (needFaceOverlayGl) R.string.notice_face_overlay_preview_only
                        else R.string.notice_filter_preview_only
                    )
                )
            }
        } else {
            primaryCamera = bindSingleUseCasesWithoutEffect(
                provider, selector, preview, videoCapture, imageAnalysis, notices
            )
            _filterState.value = FilterUiState(CameraFilter.NONE, isPreviewOnlyFallback = false, isGlOverlayActive = false)
        }
        applyTorchSetting(settings, cameraInfo.lensFacing)

        val cameraLabel = if (cameraInfo.lensFacing == CameraSelector.LENS_FACING_FRONT) {
            "Front"
        } else {
            "Back"
        }
        val summary = formatConfigSummary(
            resolutionLabel = resolveActualResolutionLabel(cameraInfo, resolvedQuality, settings.videoQuality),
            fps = resolvedFpsValue,
            codec = activeCodecLabel,
            cameraLabel = cameraLabel
        )
        return BindResult(videoCapture, summary, notices)
    }

    private fun tryBindDualConcurrentCameras(
        provider: ProcessCameraProvider,
        settings: RecordingSettings,
        sharedPreview: Preview
    ): BindResult? {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_CONCURRENT)) {
            Log.w(TAG, "FEATURE_CAMERA_CONCURRENT not supported; falling back to single camera.")
            return null
        }

        val matchingPair = provider.availableConcurrentCameraInfos.firstOrNull { pair ->
            pair.any { it.lensFacing == CameraSelector.LENS_FACING_BACK } &&
                pair.any { it.lensFacing == CameraSelector.LENS_FACING_FRONT }
        } ?: run {
            Log.w(TAG, "No concurrent back+front camera pair found; falling back to single camera.")
            return null
        }

        val backInfo = matchingPair.first { it.lensFacing == CameraSelector.LENS_FACING_BACK }
        val frontInfo = matchingPair.first { it.lensFacing == CameraSelector.LENS_FACING_FRONT }
        val pairInfos = listOf(backInfo, frontInfo)

        val notices = mutableListOf<String>()
        if (settings.faceDetectionEnabled || settings.bodyDetectionEnabled) {
            releaseVisionDetection()
            notices.add(getString(R.string.notice_face_detection_dual_skipped))
        }
        val requestedFilter = CameraFilter.fromId(settings.selectedFilter)
        if (requestedFilter != CameraFilter.NONE) {
            _filterState.value = FilterUiState(requestedFilter, isPreviewOnlyFallback = true)
            notices.add(getString(R.string.notice_filter_preview_only))
        } else {
            _filterState.value = FilterUiState(CameraFilter.NONE, isPreviewOnlyFallback = false)
        }

        val (resolvedQuality, qualityNotice) = resolveSupportedQuality(
            cameraInfos = pairInfos,
            requested = settings.videoQuality
        )
        qualityNotice?.let { notices.add(it) }

        val (resolvedFpsRange, resolvedFpsValue, fpsNotice) = resolveSupportedFps(
            cameraInfos = pairInfos,
            requestedFps = settings.fps.fps,
            isDualMode = true
        )
        fpsNotice?.let { notices.add(it) }

        val primaryInfo = if (settings.cameraMode == CameraMode.DUAL_BACK_SMALL_FRONT_LARGE) {
            frontInfo
        } else {
            backInfo
        }
        val (activeCodecLabel, codecNotice) = resolveActiveCodec(
            cameraInfo = primaryInfo,
            resolvedQuality = resolvedQuality,
            requestedCodec = settings.codec
        )
        codecNotice?.let { notices.add(it) }

        return try {
            val qualitySelector = QualitySelector.from(
                resolvedQuality,
                FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
            )
            val recorder = Recorder.Builder()
                .setQualitySelector(qualitySelector)
                .build()
            val videoCapture = VideoCapture.Builder(recorder)
                .setTargetFrameRate(resolvedFpsRange)
                .build()

            val sharedUseCases = UseCaseGroup.Builder()
                .addUseCase(sharedPreview)
                .addUseCase(videoCapture)
                .build()

            val (backComposition, frontComposition) = buildDualCompositionSettings(settings.cameraMode)

            val backConfig = SingleCameraConfig(
                backInfo.cameraSelector,
                sharedUseCases,
                backComposition,
                this
            )
            val frontConfig = SingleCameraConfig(
                frontInfo.cameraSelector,
                sharedUseCases,
                frontComposition,
                this
            )

            val orderedConfigs = when (settings.cameraMode) {
                CameraMode.DUAL_BACK_SMALL_FRONT_LARGE -> listOf(frontConfig, backConfig)
                else -> listOf(backConfig, frontConfig)
            }

            val concurrentCamera = provider.bindToLifecycle(orderedConfigs)
            val backCamera = concurrentCamera.cameras.firstOrNull {
                it.cameraInfo.lensFacing == CameraSelector.LENS_FACING_BACK
            }
            primaryCamera = backCamera ?: concurrentCamera.cameras.firstOrNull()
            if (backCamera != null && backCamera.cameraInfo.hasFlashUnit()) {
                backCamera.cameraControl.enableTorch(settings.torchEnabled)
            }

            val summary = formatConfigSummary(
                resolutionLabel = resolveActualResolutionLabel(primaryInfo, resolvedQuality, settings.videoQuality),
                fps = resolvedFpsValue,
                codec = activeCodecLabel,
                cameraLabel = "Dual"
            )
            BindResult(videoCapture, summary, notices)
        } catch (exc: Exception) {
            Log.w(TAG, "ConcurrentCamera bind failed; falling back to single camera.", exc)
            null
        }
    }

    private fun buildDualCompositionSettings(
        mode: CameraMode
    ): Pair<CompositionSettings, CompositionSettings> {
        val fullFrame = CompositionSettings.Builder()
            .setAlpha(1.0f)
            .setOffset(0.0f, 0.0f)
            .setScale(1.0f, 1.0f)
            .build()

        val pipOverlay = CompositionSettings.Builder()
            .setAlpha(1.0f)
            .setOffset(0.55f, 0.55f)
            .setScale(0.35f, 0.35f)
            .build()

        return when (mode) {
            CameraMode.DUAL_FRONT_SMALL_BACK_LARGE -> fullFrame to pipOverlay
            CameraMode.DUAL_BACK_SMALL_FRONT_LARGE -> pipOverlay to fullFrame
            CameraMode.DUAL_HALF_HALF -> {
                val topHalf = CompositionSettings.Builder()
                    .setAlpha(1.0f)
                    .setOffset(0.0f, -0.5f)
                    .setScale(1.0f, 0.5f)
                    .build()
                val bottomHalf = CompositionSettings.Builder()
                    .setAlpha(1.0f)
                    .setOffset(0.0f, 0.5f)
                    .setScale(1.0f, 0.5f)
                    .build()
                topHalf to bottomHalf
            }
            else -> fullFrame to fullFrame
        }
    }

    private fun resolveSupportedQuality(
        cameraInfos: List<CameraInfo>,
        requested: VideoQuality
    ): Pair<Quality, String?> {
        val perCameraQualities = cameraInfos.map { info ->
            Recorder.getVideoCapabilities(info).getSupportedQualities(DynamicRange.SDR)
        }
        val commonQualities = perCameraQualities
            .reduceOrNull { acc, list -> acc.filter { it in list } }
            .orEmpty()

        val target = requested.cameraXQuality
        if (commonQualities.isEmpty() || target in commonQualities) {
            return target to null
        }

        val fallbackOrder = listOf(Quality.FHD, Quality.HD, Quality.SD, Quality.LOWEST)
        val bestFallback = fallbackOrder.firstOrNull { it in commonQualities } ?: commonQualities.first()
        val notice = getString(
            R.string.notice_quality_fallback,
            requested.label,
            qualityDisplayName(bestFallback)
        )
        return bestFallback to notice
    }

    private data class FpsResolution(
        val range: Range<Int>,
        val displayFps: Int,
        val notice: String?
    )

    private fun resolveSupportedFps(
        cameraInfos: List<CameraInfo>,
        requestedFps: Int,
        isDualMode: Boolean
    ): FpsResolution {
        val perCameraRanges = cameraInfos.map { it.supportedFrameRateRanges }
        val commonRanges = perCameraRanges
            .reduceOrNull { acc, set -> acc.intersect(set) }
            .orEmpty()

        // Concurrent dual mode typically caps frame rate at 30 fps on hardware
        val effectiveTarget = if (isDualMode && requestedFps > 30) 30 else requestedFps

        val exactFixed = commonRanges.firstOrNull {
            it.lower == effectiveTarget && it.upper == effectiveTarget
        }
        if (exactFixed != null) {
            val notice = if (effectiveTarget != requestedFps) {
                getString(R.string.notice_fps_fallback, requestedFps, effectiveTarget)
            } else {
                null
            }
            return FpsResolution(exactFixed, effectiveTarget, notice)
        }

        val enclosingRange = commonRanges
            .filter { it.lower <= effectiveTarget && it.upper >= effectiveTarget }
            .minByOrNull { it.upper - it.lower }
        if (enclosingRange != null) {
            val notice = if (effectiveTarget != requestedFps) {
                getString(R.string.notice_fps_fallback, requestedFps, effectiveTarget)
            } else {
                null
            }
            return FpsResolution(Range(effectiveTarget, effectiveTarget), effectiveTarget, notice)
        }

        val bestFallback = commonRanges
            .filter { it.upper <= 30 }
            .maxByOrNull { it.upper }
            ?: commonRanges.maxByOrNull { it.upper }
            ?: Range(30, 30)

        val fallbackFps = bestFallback.upper
        val notice = if (fallbackFps != requestedFps) {
            getString(R.string.notice_fps_fallback, requestedFps, fallbackFps)
        } else {
            null
        }
        return FpsResolution(bestFallback, fallbackFps, notice)
    }

    private fun resolveActiveCodec(
        cameraInfo: CameraInfo,
        resolvedQuality: Quality,
        requestedCodec: VideoCodecOption
    ): Pair<String, String?> {
        if (requestedCodec == VideoCodecOption.H264_AVC) {
            return "H.264 (AVC)" to null
        }

        val profiles = Recorder.getVideoCapabilities(cameraInfo)
            .getProfiles(resolvedQuality, DynamicRange.SDR)
        val hasHevcInCameraProfile = profiles?.videoProfiles?.any {
            it.mediaType.equals("video/hevc", ignoreCase = true)
        } == true
        val hasHevcSystemEncoder = SettingsRepository.isHevcEncoderSupported()

        return if (hasHevcInCameraProfile && hasHevcSystemEncoder) {
            "H.265 (HEVC)" to null
        } else {
            val notice = getString(R.string.notice_codec_fallback)
            "H.264 (AVC)" to notice
        }
    }

    private fun resolveActualResolutionLabel(
        cameraInfo: CameraInfo,
        resolvedQuality: Quality,
        requestedQuality: VideoQuality
    ): String {
        val profile = Recorder.getVideoCapabilities(cameraInfo)
            .getProfiles(resolvedQuality, DynamicRange.SDR)
            ?.videoProfiles
            ?.firstOrNull()
        return if (profile != null) {
            "${profile.width}x${profile.height}"
        } else {
            if (resolvedQuality == requestedQuality.cameraXQuality) {
                requestedQuality.label.substringBefore(" ")
            } else {
                qualityDisplayName(resolvedQuality)
            }
        }
    }

    private fun formatConfigSummary(
        resolutionLabel: String,
        fps: Int,
        codec: String,
        cameraLabel: String
    ): String {
        val shortCodec = if (codec.contains("265")) "H.265" else "H.264"
        return "$cameraLabel · $resolutionLabel · ${fps}fps · $shortCodec"
    }

    private fun qualityDisplayName(quality: Quality): String = when (quality) {
        Quality.UHD -> "2160p"
        Quality.FHD -> "1080p"
        Quality.HD -> "720p"
        Quality.SD -> "480p/360p"
        Quality.LOWEST -> "240p"
        else -> quality.toString()
    }

    private fun resolveAvailableCameraSelector(
        provider: ProcessCameraProvider,
        preferredLensFacing: Int
    ): CameraSelector {
        val preferredSelector = if (preferredLensFacing == CameraSelector.LENS_FACING_FRONT) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }
        return if (runCatching { provider.hasCamera(preferredSelector) }.getOrDefault(false)) {
            preferredSelector
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }
    }

    private fun bindSingleUseCasesWithoutEffect(
        provider: ProcessCameraProvider,
        selector: CameraSelector,
        preview: Preview,
        videoCapture: VideoCapture<Recorder>,
        imageAnalysis: ImageAnalysis?,
        notices: MutableList<String>
    ): Camera {
        return if (imageAnalysis != null) {
            try {
                provider.bindToLifecycle(this, selector, preview, videoCapture, imageAnalysis)
            } catch (exc: Exception) {
                Log.w(TAG, "3-UseCase bind with ImageAnalysis failed; falling back to Preview + VideoCapture", exc)
                releaseVisionDetection()
                notices.add(getString(R.string.notice_vision_3usecase_fallback))
                provider.unbindAll()
                provider.bindToLifecycle(this, selector, preview, videoCapture)
            }
        } else {
            provider.bindToLifecycle(this, selector, preview, videoCapture)
        }
    }

    private fun fallbackToNoEffectFromGlError(
        provider: ProcessCameraProvider,
        selector: CameraSelector,
        preview: Preview,
        videoCapture: VideoCapture<Recorder>,
        imageAnalysis: ImageAnalysis?,
        requestedFilter: CameraFilter,
        wasFaceOverlay: Boolean
    ) {
        try {
            releaseFilterProcessor()
            provider.unbindAll()
            val fallbackNotices = mutableListOf<String>()
            primaryCamera = bindSingleUseCasesWithoutEffect(
                provider, selector, preview, videoCapture, imageAnalysis, fallbackNotices
            )
            preview.surfaceProvider = primarySurfaceProvider
            _filterState.value = FilterUiState(
                filter = requestedFilter,
                isPreviewOnlyFallback = true,
                isGlOverlayActive = false
            )
            val fallbackMsg = if (wasFaceOverlay) {
                getString(R.string.notice_face_overlay_preview_only)
            } else {
                getString(R.string.notice_filter_preview_only)
            }
            appendStatusNotice(fallbackMsg)
        } catch (exc: Exception) {
            Log.e(TAG, "Failed GL error recovery fallback", exc)
        }
    }

    private fun releaseFilterProcessor() {
        activeFilterProcessor?.release()
        activeFilterProcessor = null
    }

    private fun buildExpressionOrFallbackImageAnalysis(
        isFrontCamera: Boolean,
        settings: RecordingSettings,
        notices: MutableList<String>
    ): ImageAnalysis {
        releaseVisionDetection()
        _faceCount.value = 0

        val mpProcessor = MediaPipeFaceLandmarkerProcessor.createOrNull(
            context = applicationContext,
            isFrontCamera = isFrontCamera,
            maxFaces = 1,
            onResult = { exprResult ->
                _expressionResult.value = exprResult
                _faceCount.value = exprResult.landmarks.size

                // Forward MediaPipe face bounds to GL VideoCapture overlay when active
                val glFaces = exprResult.landmarks.map { pts ->
                    var minX = 1f
                    var minY = 1f
                    var maxX = 0f
                    var maxY = 0f
                    for (p in pts) {
                        if (p.x < minX) minX = p.x
                        if (p.y < minY) minY = p.y
                        if (p.x > maxX) maxX = p.x
                        if (p.y > maxY) maxY = p.y
                    }
                    DetectedFace(
                        trackingId = null,
                        boundingBox = android.graphics.RectF(minX, minY, maxX, maxY),
                        landmarks = emptyList(),
                        headEulerAngleZ = exprResult.metrics?.rollDeg ?: 0f,
                        isMatched = settings.alwaysOverlayOnAnyFace,
                        matchConfidence = if (settings.alwaysOverlayOnAnyFace) 1f else 0f
                    )
                }
                activeFilterProcessor?.updateDetectedFaces(glFaces)
            },
            onRuntimeError = { err ->
                Log.w(TAG, "MediaPipe runtime error; expression result cleared", err)
            }
        )

        if (mpProcessor != null) {
            val executor = Executors.newSingleThreadExecutor()
            visionAnalysisExecutor = executor
            activeMediaPipeProcessor = mpProcessor.apply { setPaused(isVisionPaused) }
            return ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .apply {
                    setAnalyzer(executor, mpProcessor)
                }
        }

        // Model missing or failed to init -> fall back cleanly to ML Kit VisionAnalyzer
        notices.add(getString(R.string.notice_mediapipe_model_missing))
        return buildVisionImageAnalysis(
            isFrontCamera = isFrontCamera,
            enableFace = true,
            enablePose = settings.bodyDetectionEnabled,
            enableFaceMatch = settings.faceMatchEnabled,
            matchThreshold = settings.faceMatchThreshold
        )
    }

    private fun buildVisionImageAnalysis(
        isFrontCamera: Boolean,
        enableFace: Boolean,
        enablePose: Boolean,
        enableFaceMatch: Boolean,
        matchThreshold: Float
    ): ImageAnalysis {
        releaseVisionDetection()
        if (enableFace) _faceCount.value = 0
        if (enablePose) _bodyDetected.value = false

        val refEmbedding = if (enableFaceMatch) {
            ReferenceFaceStorage.loadReferenceEmbedding(applicationContext)
        } else {
            null
        }
        val extractor = if (refEmbedding != null) {
            FaceEmbeddingExtractor(applicationContext).also { activeEmbeddingExtractor = it }
        } else {
            null
        }

        val executor = Executors.newSingleThreadExecutor()
        visionAnalysisExecutor = executor
        val analyzer = VisionAnalyzer(
            isFrontCamera = isFrontCamera,
            enableFace = enableFace,
            enablePose = enablePose,
            embeddingExtractor = extractor,
            referenceEmbedding = refEmbedding,
            matchThreshold = matchThreshold,
            onFacesDetected = { result ->
                activeFilterProcessor?.updateDetectedFaces(result.faces)
                _faceDetections.value = result
                _faceCount.value = result.faces.size
            },
            onPoseDetected = { result ->
                _poseDetections.value = result
                _bodyDetected.value = result.hasPerson
            }
        )
        activeVisionAnalyzer = analyzer.apply { setPaused(isVisionPaused) }

        return ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
            .apply {
                setAnalyzer(executor, analyzer)
            }
    }

    private fun releaseVisionDetection() {
        activeVisionAnalyzer?.close()
        activeVisionAnalyzer = null
        activeMediaPipeProcessor?.close()
        activeMediaPipeProcessor = null
        activeEmbeddingExtractor?.close()
        activeEmbeddingExtractor = null
        visionAnalysisExecutor?.shutdownNow()
        visionAnalysisExecutor = null
        _faceDetections.value = null
        _faceCount.value = null
        _poseDetections.value = null
        _bodyDetected.value = null
        _expressionResult.value = null
    }

    private fun observePrimaryCameraZoom() {
        val cam = primaryCamera ?: return
        cam.cameraInfo.zoomState.observe(this) { state ->
            _zoomState.value = ZoomUiState(
                currentRatio = state.zoomRatio,
                minRatio = state.minZoomRatio,
                maxRatio = state.maxZoomRatio
            )
        }
    }

    private fun startDeviceAudioIfConfigured(settings: RecordingSettings) {
        if (settings.audioSource != AudioSourceOption.DEVICE) {
            deviceAudioCaptureManager.stopCapture()
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            appendStatusNotice(getString(R.string.notice_device_audio_api29))
            return
        }
        if (mediaProjectionDeclined) {
            appendStatusNotice(getString(R.string.notice_device_audio_declined))
            return
        }
        val code = mediaProjectionResultCode
        val data = mediaProjectionData
        if (code == null || data == null) {
            // Waiting for MainActivity to supply MediaProjection consent
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && isForegroundActive) {
            val currentTitle = getString(R.string.notification_title_initializing)
            val currentText = getString(R.string.notification_text_initializing)
            startForeground(
                NOTIFICATION_ID,
                buildOngoingNotification(currentTitle, currentText),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        }

        deviceAudioCaptureManager.startCapture(code, data) { notice ->
            appendStatusNotice(notice)
        }
    }

    private fun applyTorchSetting(settings: RecordingSettings, lensFacing: Int) {
        val cam = primaryCamera ?: return
        val isBackActive = lensFacing == CameraSelector.LENS_FACING_BACK
        if (cam.cameraInfo.hasFlashUnit()) {
            cam.cameraControl.enableTorch(isBackActive && settings.torchEnabled)
        }
    }

    private fun disableTorchSafely() {
        try {
            if (primaryCamera?.cameraInfo?.hasFlashUnit() == true) {
                primaryCamera?.cameraControl?.enableTorch(false)
            }
        } catch (_: Exception) {
        }
    }

    // region VideoSegmentManager.Listener

    override fun onSegmentStarted(partNumber: Int, fileName: String) {
        _isRecording.value = true
        val totalSeconds = currentSettings.segmentInterval.durationMs?.let { it / 1000L }
        _uiState.value = RecordingUiState.Recording(
            partNumber = partNumber,
            fileName = fileName,
            elapsedSeconds = 0L,
            totalSeconds = totalSeconds,
            cameraMode = currentSettings.cameraMode,
            isDualCameraActive = isDualCameraActive,
            activeConfigSummary = activeConfigSummary,
            statusNotice = activeStatusNotice
        )
        updateNotification(
            title = getString(R.string.notification_title_recording, partNumber),
            text = "${formatNotificationElapsed(0L, totalSeconds)} • $activeConfigSummary"
        )
    }

    override fun onSegmentTimerTick(elapsedSeconds: Long, totalSeconds: Long?) {
        val current = _uiState.value
        val partNumber = if (current is RecordingUiState.Recording) current.partNumber else 1
        val fileName = if (current is RecordingUiState.Recording) current.fileName else ""

        _uiState.value = RecordingUiState.Recording(
            partNumber = partNumber,
            fileName = fileName,
            elapsedSeconds = elapsedSeconds,
            totalSeconds = totalSeconds,
            cameraMode = currentSettings.cameraMode,
            isDualCameraActive = isDualCameraActive,
            activeConfigSummary = activeConfigSummary,
            statusNotice = activeStatusNotice
        )

        updateNotification(
            title = getString(R.string.notification_title_recording, partNumber),
            text = "${formatNotificationElapsed(elapsedSeconds, totalSeconds)} • $activeConfigSummary"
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
        handleFatalError(message, triggerAlarm = currentSettings.lowStorageAlarmEnabled)
    }

    override fun onRotationError(errorMessage: String) {
        Log.e(TAG, "Rotation error: $errorMessage")
        handleFatalError(errorMessage, triggerAlarm = false)
    }

    override fun onRecordingStopped() {
        _isRecording.value = false
        _uiState.value = RecordingUiState.Stopped
    }

    // endregion

    private fun handleFatalError(message: String, triggerAlarm: Boolean) {
        _isRecording.value = false
        noticeDismissJob?.cancel()
        noticeDismissJob = null
        releaseVisionDetection()
        releaseFilterProcessor()
        releaseWakeLock()
        disableTorchSafely()
        cameraProvider?.unbindAll()
        isCameraInitialized = false
        isDualCameraActive = false
        activeConfigSummary = ""
        activeStatusNotice = null

        if (isForegroundActive) {
            stopForeground(STOP_FOREGROUND_DETACH)
            isForegroundActive = false
        }

        if (triggerAlarm) {
            startAlarmPlayer()
            _uiState.value = RecordingUiState.Error(message, isAlarmPlaying = true)
            showLowStorageAlarmNotification(message)
            return
        }

        _uiState.value = RecordingUiState.Error(message, isAlarmPlaying = false)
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

    private fun startAlarmPlayer() {
        stopAlarmPlayer()
        try {
            val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            alarmPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(applicationContext, alarmUri)
                isLooping = true
                prepare()
                start()
            }
        } catch (exc: Exception) {
            Log.e(TAG, "Failed to start low-storage alarm sound", exc)
        }
    }

    private fun stopAlarmPlayer() {
        try {
            alarmPlayer?.apply {
                if (isPlaying) stop()
                release()
            }
        } catch (_: Exception) {
        } finally {
            alarmPlayer = null
        }
    }

    private fun showLowStorageAlarmNotification(message: String) {
        val dismissIntent = Intent(this, RecordingService::class.java).apply {
            action = ACTION_DISMISS_ALARM
        }
        val dismissPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_DISMISS_ALARM,
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, ALARM_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(getString(R.string.notification_title_low_storage_alarm))
            .setContentText(message)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setContentIntent(createOpenAppIntent())
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.action_dismiss_alarm),
                dismissPendingIntent
            )
            .build()

        notificationManager.notify(ALARM_NOTIFICATION_ID, notification)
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

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val recordingChannel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_description)
                setShowBadge(false)
            }
            val alarmChannel = NotificationChannel(
                ALARM_CHANNEL_ID,
                getString(R.string.alarm_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = getString(R.string.alarm_channel_description)
            }
            notificationManager.createNotificationChannel(recordingChannel)
            notificationManager.createNotificationChannel(alarmChannel)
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
        } finally {
            wakeLock = null
        }
    }

    private fun formatNotificationElapsed(elapsedSeconds: Long, totalSeconds: Long?): String {
        val elapsedStr = formatDuration(elapsedSeconds)
        return if (totalSeconds != null) {
            getString(R.string.notification_text_elapsed, elapsedStr, formatDuration(totalSeconds))
        } else {
            getString(R.string.notification_text_elapsed_unlimited, elapsedStr)
        }
    }

    private fun formatDuration(totalSeconds: Long): String {
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }

    override fun onDestroy() {
        stopAlarmPlayer()
        deviceAudioCaptureManager.stopCapture()
        releaseVisionDetection()
        releaseFilterProcessor()
        segmentManager.stop()
        releaseWakeLock()
        disableTorchSafely()
        cameraProvider?.unbindAll()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "RecordingService"
        private const val WAKE_LOCK_TIMEOUT_MS = 6 * 60 * 60 * 1000L
        private const val NOTICE_AUTO_DISMISS_MS = 4000L

        const val NOTIFICATION_CHANNEL_ID = "continuous_recording_channel"
        const val ALARM_CHANNEL_ID = "low_storage_alarm_channel"
        const val NOTIFICATION_ID = 1001
        const val ALARM_NOTIFICATION_ID = 1002

        private const val REQUEST_CODE_OPEN_APP = 100
        private const val REQUEST_CODE_STOP = 101
        private const val REQUEST_CODE_DISMISS_ALARM = 102

        const val ACTION_START_RECORDING = "com.example.continuousrecorder.action.START"
        const val ACTION_STOP_RECORDING = "com.example.continuousrecorder.action.STOP"
        const val ACTION_APPLY_SETTINGS = "com.example.continuousrecorder.action.APPLY_SETTINGS"
        const val ACTION_DISMISS_ALARM = "com.example.continuousrecorder.action.DISMISS_ALARM"
        const val ACTION_RESET_ZOOM = "com.example.continuousrecorder.action.RESET_ZOOM"
    }
}
