package com.example.continuousrecorder.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.continuousrecorder.R
import com.example.continuousrecorder.databinding.ActivityMainBinding
import com.example.continuousrecorder.service.RecordingService
import com.example.continuousrecorder.service.RecordingService.RecordingUiState
import com.example.continuousrecorder.service.RecordingService.ZoomUiState
import com.example.continuousrecorder.settings.AudioSourceOption
import com.example.continuousrecorder.settings.CameraMode
import com.example.continuousrecorder.settings.SettingsRepository
import com.example.continuousrecorder.util.PermissionHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

/**
 * Main camera screen hosting [androidx.camera.view.PreviewView] with two-finger pinch-to-zoom,
 * live zoom badge + reset-to-1x control, and [RecordingService] coordination.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var scaleGestureDetector: ScaleGestureDetector

    private var recordingService: RecordingService? = null
    private var isBound = false
    private var uiStateJob: Job? = null
    private var latestZoomState = ZoomUiState()
    private var latestIsRecording = false
    private var hasPromptedMediaProjection = false
    private var isNavigatingToChildScreen = false
    private var userStoppedRecording = false
    private var pulseAnimator: ObjectAnimator? = null

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? RecordingService.LocalBinder ?: return
            val boundService = binder.getService()
            recordingService = boundService
            isBound = true

            boundService.attachPreviewSurfaceProvider(binding.previewView.surfaceProvider)
            observeServiceState(boundService)
            maybePromptDeviceAudioProjection()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            uiStateJob?.cancel()
            uiStateJob = null
            recordingService = null
            isBound = false
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        if (PermissionHelper.hasAllPermissions(this)) {
            onAllPermissionsGranted()
        } else {
            showPermissionsRequiredState()
        }
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            recordingService?.onMediaProjectionResult(result.resultCode, result.data)
        } else {
            recordingService?.onMediaProjectionDeclined()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settingsRepository = SettingsRepository(this)
        applySystemBarInsets()

        scaleGestureDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val service = recordingService ?: return false
                    if (!latestZoomState.isSupported) return false
                    val newRatio = (latestZoomState.currentRatio * detector.scaleFactor)
                        .coerceIn(latestZoomState.minRatio, latestZoomState.maxRatio)
                    service.setZoomRatio(newRatio)
                    return true
                }
            }
        )

        binding.previewView.setOnTouchListener { _, event ->
            scaleGestureDetector.onTouchEvent(event)
            true
        }

        binding.zoomBadgeButton.setOnClickListener {
            recordingService?.resetZoom()
        }

        binding.statusNoticeText.setOnClickListener {
            recordingService?.clearStatusNotice()
        }

        binding.filesButton.setOnClickListener {
            isNavigatingToChildScreen = true
            startActivity(Intent(this, RecordedFilesActivity::class.java))
        }

        binding.settingsButton.setOnClickListener {
            hasPromptedMediaProjection = false
            isNavigatingToChildScreen = true
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        binding.grantPermissionsButton.setOnClickListener {
            requestMissingPermissions()
        }

        binding.stopRecordingButton.setOnClickListener {
            userStoppedRecording = true
            stopRecordingFromUi()
        }

        binding.restartRecordingButton.setOnClickListener {
            userStoppedRecording = false
            hasPromptedMediaProjection = false
            startAndBindRecordingService()
        }

        binding.dismissAlarmButton.setOnClickListener {
            recordingService?.dismissLowStorageAlarm()
        }

        setupQuickToggleChips()
        refreshQuickChipsUi()

        if (PermissionHelper.hasAllPermissions(this)) {
            onAllPermissionsGranted()
        } else {
            requestMissingPermissions()
        }
    }

    override fun onStart() {
        super.onStart()
        isNavigatingToChildScreen = false
        refreshQuickChipsUi()
        if (PermissionHelper.hasAllPermissions(this)) {
            if (!userStoppedRecording) {
                startAndBindRecordingService()
            } else {
                bindToRecordingService()
            }
            recordingService?.attachPreviewSurfaceProvider(binding.previewView.surfaceProvider)
            maybePromptDeviceAudioProjection()
        }
    }

    private fun applySystemBarInsets() {
        val baseTopMargin = resources.getDimensionPixelSize(R.dimen.space_md)
        val baseBottomMargin = resources.getDimensionPixelSize(R.dimen.space_lg)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.topStatusContainer.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = baseTopMargin + bars.top
            }
            binding.bottomDockContainer.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = baseBottomMargin + bars.bottom
            }
            insets
        }
    }

    private fun setupQuickToggleChips() {
        binding.chipCameraMode.setOnClickListener {
            val current = settingsRepository.current().cameraMode
            val next = when (current) {
                CameraMode.BACK -> CameraMode.FRONT
                CameraMode.FRONT -> CameraMode.DUAL_FRONT_SMALL_BACK_LARGE
                else -> CameraMode.BACK
            }
            val allowTorch = next != CameraMode.FRONT
            settingsRepository.update {
                it.copy(
                    cameraMode = next,
                    torchEnabled = if (allowTorch) it.torchEnabled else false
                )
            }
            refreshQuickChipsUi()
            applySettingsToService()
        }

        binding.chipTorch.setOnClickListener {
            val current = settingsRepository.current()
            if (current.cameraMode == CameraMode.FRONT) return@setOnClickListener
            val nextTorch = !current.torchEnabled
            settingsRepository.update { it.copy(torchEnabled = nextTorch) }
            recordingService?.setLiveTorchEnabled(nextTorch)
            refreshQuickChipsUi()
        }

        binding.chipAudio.setOnClickListener {
            val nextAudio = when (settingsRepository.current().audioSource) {
                AudioSourceOption.MIC -> AudioSourceOption.OFF
                AudioSourceOption.OFF -> AudioSourceOption.DEVICE
                AudioSourceOption.DEVICE -> AudioSourceOption.MIC
            }
            settingsRepository.update { it.copy(audioSource = nextAudio) }
            refreshQuickChipsUi()
            if (nextAudio == AudioSourceOption.DEVICE) {
                hasPromptedMediaProjection = false
                maybePromptDeviceAudioProjection()
            }
            applySettingsToService()
        }
    }

    private fun applySettingsToService() {
        val intent = Intent(this, RecordingService::class.java).apply {
            action = RecordingService.ACTION_APPLY_SETTINGS
        }
        startService(intent)
    }

    private fun refreshQuickChipsUi() {
        val settings = settingsRepository.current()
        binding.chipCameraMode.text = when (settings.cameraMode) {
            CameraMode.BACK -> getString(R.string.chip_camera_back)
            CameraMode.FRONT -> getString(R.string.chip_camera_front)
            else -> getString(R.string.chip_camera_dual)
        }

        val allowTorch = settings.cameraMode != CameraMode.FRONT
        binding.chipTorch.isEnabled = allowTorch
        binding.chipTorch.alpha = if (allowTorch) 1.0f else 0.45f
        binding.chipTorch.text = if (allowTorch && settings.torchEnabled) {
            getString(R.string.chip_torch_on)
        } else {
            getString(R.string.chip_torch_off)
        }

        binding.chipAudio.text = when (settings.audioSource) {
            AudioSourceOption.MIC -> getString(R.string.chip_audio_mic)
            AudioSourceOption.OFF -> getString(R.string.chip_audio_off)
            AudioSourceOption.DEVICE -> getString(R.string.chip_audio_device)
        }
    }

    override fun onStop() {
        val keepRecording = settingsRepository.current().keepRecordingOnScreenLock
        recordingService?.attachPreviewSurfaceProvider(null)

        if (!keepRecording && !isChangingConfigurations && !isNavigatingToChildScreen) {
            userStoppedRecording = true
            stopRecordingFromUi()
        }

        if (isBound) {
            unbindService(serviceConnection)
            isBound = false
        }
        recordingService = null
        uiStateJob?.cancel()
        uiStateJob = null
        super.onStop()
    }

    private fun maybePromptDeviceAudioProjection() {
        if (hasPromptedMediaProjection) return
        if (settingsRepository.current().audioSource != AudioSourceOption.DEVICE) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return

        hasPromptedMediaProjection = true
        val projectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(projectionManager.createScreenCaptureIntent())
    }

    private fun requestMissingPermissions() {
        val missing = PermissionHelper.missingPermissions(this)
        if (missing.isEmpty()) {
            onAllPermissionsGranted()
        } else {
            permissionLauncher.launch(missing)
        }
    }

    private fun showPermissionsRequiredState() {
        binding.statusText.text = getString(R.string.status_permissions_required)
        binding.segmentTimerText.text = getString(R.string.segment_timer_default)
        binding.activeConfigText.visibility = View.GONE
        binding.statusNoticeText.visibility = View.GONE
        binding.zoomBadgeButton.visibility = View.GONE
        binding.grantPermissionsButton.visibility = View.VISIBLE
        binding.stopRecordingButton.visibility = View.GONE
        binding.restartRecordingButton.visibility = View.GONE
        binding.dismissAlarmButton.visibility = View.GONE
    }

    private fun onAllPermissionsGranted() {
        binding.grantPermissionsButton.visibility = View.GONE
        startAndBindRecordingService()
    }

    private fun startAndBindRecordingService() {
        val startIntent = Intent(this, RecordingService::class.java).apply {
            action = RecordingService.ACTION_START_RECORDING
        }
        ContextCompat.startForegroundService(this, startIntent)
        bindToRecordingService()
    }

    private fun bindToRecordingService() {
        if (isBound) return
        val bindIntent = Intent(this, RecordingService::class.java)
        bindService(bindIntent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun stopRecordingFromUi() {
        val service = recordingService
        if (service != null) {
            service.stopRecordingAndService()
        } else {
            val stopIntent = Intent(this, RecordingService::class.java).apply {
                action = RecordingService.ACTION_STOP_RECORDING
            }
            startService(stopIntent)
        }
    }

    private fun observeServiceState(service: RecordingService) {
        uiStateJob?.cancel()
        uiStateJob = lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    service.isRecording.collect { active ->
                        latestIsRecording = active
                        updatePrimaryActionButtons(
                            isRecordingActive = active,
                            isInitializing = service.uiState.value is RecordingUiState.Initializing
                        )
                    }
                }
                launch {
                    service.uiState.collect { state ->
                        renderUiState(state)
                    }
                }
                launch {
                    service.zoomState.collect { zoom ->
                        latestZoomState = zoom
                        renderZoomBadge(zoom)
                    }
                }
            }
        }
    }

    private fun updatePrimaryActionButtons(isRecordingActive: Boolean, isInitializing: Boolean) {
        if (isRecordingActive) {
            binding.stopRecordingButton.visibility = View.VISIBLE
            binding.restartRecordingButton.visibility = View.GONE
        } else {
            binding.stopRecordingButton.visibility = View.GONE
            binding.restartRecordingButton.visibility = View.VISIBLE
            binding.restartRecordingButton.isEnabled = !isInitializing
        }
    }

    private fun renderZoomBadge(zoom: ZoomUiState) {
        if (!zoom.isSupported) {
            binding.zoomBadgeButton.visibility = View.GONE
            return
        }
        binding.zoomBadgeButton.visibility = View.VISIBLE
        binding.zoomBadgeButton.text = if (abs(zoom.currentRatio - 1.0f) > 0.05f) {
            getString(R.string.zoom_badge_reset_format, zoom.currentRatio)
        } else {
            getString(R.string.zoom_badge_format, zoom.currentRatio)
        }
    }

    private fun renderUiState(state: RecordingUiState) {
        when (state) {
            RecordingUiState.Idle,
            RecordingUiState.Initializing -> {
                stopLiveDotPulse()
                binding.statusText.text = getString(R.string.status_initializing_camera)
                binding.segmentTimerText.text = getString(R.string.segment_timer_default)
                binding.activeConfigText.visibility = View.GONE
                binding.statusNoticeText.visibility = View.GONE
                updatePrimaryActionButtons(
                    isRecordingActive = latestIsRecording,
                    isInitializing = state is RecordingUiState.Initializing
                )
                binding.dismissAlarmButton.visibility = View.GONE
            }

            is RecordingUiState.Recording -> {
                startLiveDotPulse()
                binding.statusText.text = getString(R.string.save_location_active, state.partNumber)
                binding.statusText.setTextColor(getColor(R.color.text_secondary))
                val elapsedStr = formatDuration(state.elapsedSeconds)
                val totalSec = state.totalSeconds
                binding.segmentTimerText.text = if (totalSec != null) {
                    getString(R.string.segment_timer_format, elapsedStr, formatDuration(totalSec))
                } else {
                    getString(R.string.segment_timer_unlimited_format, elapsedStr)
                }

                if (state.activeConfigSummary.isNotBlank()) {
                    binding.activeConfigText.text = state.activeConfigSummary
                    binding.activeConfigText.visibility = View.VISIBLE
                } else {
                    binding.activeConfigText.visibility = View.GONE
                }

                if (!state.statusNotice.isNullOrBlank()) {
                    binding.statusNoticeText.text = state.statusNotice
                    binding.statusNoticeText.visibility = View.VISIBLE
                } else {
                    binding.statusNoticeText.visibility = View.GONE
                }

                updatePrimaryActionButtons(isRecordingActive = latestIsRecording, isInitializing = false)
                binding.dismissAlarmButton.visibility = View.GONE
            }

            RecordingUiState.Stopped -> {
                stopLiveDotPulse()
                binding.statusText.text = getString(R.string.status_recording_stopped)
                binding.segmentTimerText.text = getString(R.string.segment_timer_default)
                binding.activeConfigText.visibility = View.GONE
                binding.statusNoticeText.visibility = View.GONE
                binding.zoomBadgeButton.visibility = View.GONE
                updatePrimaryActionButtons(isRecordingActive = false, isInitializing = false)
                binding.dismissAlarmButton.visibility = View.GONE
            }

            is RecordingUiState.Error -> {
                stopLiveDotPulse()
                binding.statusText.text = getString(R.string.status_recording_error, state.message)
                binding.statusText.setTextColor(
                    getColor(
                        if (state.isAlarmPlaying) R.color.accent_warning_amber
                        else R.color.accent_recording_red
                    )
                )
                binding.activeConfigText.visibility = View.GONE
                binding.statusNoticeText.visibility = View.GONE
                binding.zoomBadgeButton.visibility = View.GONE
                updatePrimaryActionButtons(isRecordingActive = false, isInitializing = false)
                binding.dismissAlarmButton.visibility =
                    if (state.isAlarmPlaying) View.VISIBLE else View.GONE
            }
        }
    }

    private fun startLiveDotPulse() {
        binding.liveRecordingDot.visibility = View.VISIBLE
        binding.recBadgeText.visibility = View.VISIBLE
        if (pulseAnimator?.isRunning == true) return
        pulseAnimator = ObjectAnimator.ofFloat(binding.liveRecordingDot, View.ALPHA, 1.0f, 0.25f).apply {
            duration = 900L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun stopLiveDotPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        binding.liveRecordingDot.alpha = 1.0f
        binding.liveRecordingDot.visibility = View.GONE
        binding.recBadgeText.visibility = View.GONE
    }

    private fun formatDuration(totalSeconds: Long): String {
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}
