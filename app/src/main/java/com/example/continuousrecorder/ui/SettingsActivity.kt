package com.example.continuousrecorder.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.DynamicRange
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.Quality
import androidx.camera.video.Recorder
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.example.continuousrecorder.R
import com.example.continuousrecorder.databinding.ActivitySettingsBinding
import com.example.continuousrecorder.service.RecordingService
import com.example.continuousrecorder.settings.AudioSourceOption
import com.example.continuousrecorder.settings.CameraFilter
import com.example.continuousrecorder.settings.CameraMode
import com.example.continuousrecorder.settings.SegmentInterval
import com.example.continuousrecorder.settings.SettingsRepository
import com.example.continuousrecorder.settings.VideoCodecOption
import com.example.continuousrecorder.settings.VideoFps
import com.example.continuousrecorder.settings.VideoQuality
import com.example.continuousrecorder.vision.FaceEmbeddingExtractor
import com.example.continuousrecorder.vision.ReferenceFaceStorage
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Organized Settings screen with grouped cards, segmented chips, radio rows,
 * live active-value previews, and device capability inspection.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var settingsRepository: SettingsRepository
    private var initialSettingsSnapshot: com.example.continuousrecorder.settings.RecordingSettings? = null
    private var hasDispatchedApply = false

    private val pickPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        binding.referenceFaceStatusText.setText(R.string.reference_face_enrolling)
        lifecycleScope.launch {
            when (val result = ReferenceFaceStorage.enrollFromUri(this@SettingsActivity, uri)) {
                is ReferenceFaceStorage.EnrollResult.Success -> {
                    refreshReferenceFaceUi()
                    val modeLabel = if (result.usedTflite) "MobileFaceNet TFLite" else "On-Device Fallback"
                    Toast.makeText(
                        this@SettingsActivity,
                        "Reference face saved ($modeLabel)",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                is ReferenceFaceStorage.EnrollResult.Failure -> {
                    refreshReferenceFaceUi()
                    Toast.makeText(this@SettingsActivity, result.reason, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settingsRepository = SettingsRepository.getInstance(this)
        initialSettingsSnapshot = settingsRepository.current()
        binding.toolbar.setNavigationOnClickListener {
            dispatchApplyIfChanged()
            finish()
        }

        applySystemBarInsets()
        bindSettingsControls()
        refreshSectionPreviews()
        inspectDeviceCapabilities()

        binding.resetZoomButton.setOnClickListener {
            val intent = Intent(this, RecordingService::class.java).apply {
                action = RecordingService.ACTION_RESET_ZOOM
            }
            startService(intent)
            Toast.makeText(this, R.string.action_reset_zoom_1x, Toast.LENGTH_SHORT).show()
        }

        binding.stopAlarmButton.setOnClickListener {
            val intent = Intent(this, RecordingService::class.java).apply {
                action = RecordingService.ACTION_DISMISS_ALARM
            }
            startService(intent)
        }

        binding.applyAndCloseButton.setOnClickListener {
            dispatchApplyIfChanged(force = true)
            finish()
        }
    }

    override fun onPause() {
        super.onPause()
        if (!isChangingConfigurations) {
            dispatchApplyIfChanged()
        }
    }

    private fun dispatchApplyIfChanged(force: Boolean = false) {
        if (hasDispatchedApply) return
        if (force || settingsRepository.current() != initialSettingsSnapshot) {
            hasDispatchedApply = true
            val applyIntent = Intent(this, RecordingService::class.java).apply {
                action = RecordingService.ACTION_APPLY_SETTINGS
            }
            startService(applyIntent)
        }
    }

    private fun applySystemBarInsets() {
        val baseToolbarTop = binding.toolbar.paddingTop
        val baseBottomBarBottom = binding.bottomApplyBar.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navAndIme = insets.getInsets(
                WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.ime()
            )
            binding.toolbar.updatePadding(top = baseToolbarTop + statusBars.top)
            binding.bottomApplyBar.updatePadding(bottom = baseBottomBarBottom + navAndIme.bottom)
            insets
        }
    }

    private fun bindSettingsControls() {
        val current = settingsRepository.current()

        // 1. Camera Mode
        val cameraModeMap = mapOf(
            R.id.radioCamBack to CameraMode.BACK,
            R.id.radioCamFront to CameraMode.FRONT,
            R.id.radioCamDualFrontSmall to CameraMode.DUAL_FRONT_SMALL_BACK_LARGE,
            R.id.radioCamDualBackSmall to CameraMode.DUAL_BACK_SMALL_FRONT_LARGE,
            R.id.radioCamDualHalf to CameraMode.DUAL_HALF_HALF
        )
        val selectedCamId = cameraModeMap.entries
            .firstOrNull { it.value == current.cameraMode }?.key ?: R.id.radioCamBack
        binding.radioGroupCameraMode.check(selectedCamId)
        binding.radioGroupCameraMode.setOnCheckedChangeListener { _, checkedId ->
            val selectedMode = cameraModeMap[checkedId] ?: CameraMode.BACK
            val allowTorch = selectedMode != CameraMode.FRONT
            settingsRepository.update {
                it.copy(
                    cameraMode = selectedMode,
                    torchEnabled = if (allowTorch) it.torchEnabled else false
                )
            }
            updateTorchControlState()
            refreshSectionPreviews()
        }

        // Torch / Flash
        updateTorchControlState()
        binding.switchTorch.setOnCheckedChangeListener { _, isChecked ->
            settingsRepository.update { it.copy(torchEnabled = isChecked) }
            refreshSectionPreviews()
        }

        // Face Detection
        binding.switchFaceDetection.isChecked = current.faceDetectionEnabled
        binding.switchFaceDetection.setOnCheckedChangeListener { _, isChecked ->
            settingsRepository.update { it.copy(faceDetectionEnabled = isChecked) }
            refreshSectionPreviews()
        }

        // MediaPipe 478-Landmark Expression Mode
        binding.switchExpressionFaceMode.isChecked = current.expressionFaceModeEnabled
        binding.switchExpressionFaceMode.setOnCheckedChangeListener { _, isChecked ->
            settingsRepository.update { it.copy(expressionFaceModeEnabled = isChecked) }
            refreshSectionPreviews()
        }

        binding.switchExpressionDebugMesh.isChecked = current.showExpressionDebugMesh
        binding.switchExpressionDebugMesh.setOnCheckedChangeListener { _, isChecked ->
            settingsRepository.update { it.copy(showExpressionDebugMesh = isChecked) }
        }

        // Body / Pose Detection
        binding.switchBodyDetection.isChecked = current.bodyDetectionEnabled
        binding.switchBodyDetection.setOnCheckedChangeListener { _, isChecked ->
            settingsRepository.update { it.copy(bodyDetectionEnabled = isChecked) }
            refreshSectionPreviews()
        }

        // Color Filter
        val filterMap = mapOf(
            R.id.chipSettingsFilterNone to CameraFilter.NONE,
            R.id.chipSettingsFilterGrayscale to CameraFilter.GRAYSCALE,
            R.id.chipSettingsFilterSepia to CameraFilter.SEPIA,
            R.id.chipSettingsFilterVivid to CameraFilter.HIGH_CONTRAST,
            R.id.chipSettingsFilterNight to CameraFilter.NIGHT_BOOST,
            R.id.chipSettingsFilterCool to CameraFilter.COOL_TONE
        )
        val activeFilter = CameraFilter.fromId(current.selectedFilter)
        binding.chipGroupSettingsFilter.check(
            filterMap.entries.firstOrNull { it.value == activeFilter }?.key
                ?: R.id.chipSettingsFilterNone
        )
        binding.chipGroupSettingsFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val filter = filterMap[checkedId] ?: return@setOnCheckedStateChangeListener
            settingsRepository.update { it.copy(selectedFilter = filter.id) }
            refreshSectionPreviews()
        }

        // Reference Photo Face Match
        binding.switchFaceMatch.isChecked = current.faceMatchEnabled
        binding.switchFaceMatch.setOnCheckedChangeListener { _, isChecked ->
            settingsRepository.update { it.copy(faceMatchEnabled = isChecked) }
            refreshSectionPreviews()
        }

        binding.switchFaceMatchOverlay.isChecked = current.faceMatchOverlayEnabled
        binding.switchFaceMatchOverlay.setOnCheckedChangeListener { _, isChecked ->
            settingsRepository.update { it.copy(faceMatchOverlayEnabled = isChecked) }
            refreshSectionPreviews()
        }

        binding.switchAlwaysOverlayTest.isChecked = current.alwaysOverlayOnAnyFace
        binding.switchAlwaysOverlayTest.setOnCheckedChangeListener { _, isChecked ->
            settingsRepository.update { it.copy(alwaysOverlayOnAnyFace = isChecked) }
            refreshSectionPreviews()
        }

        binding.sliderMatchThreshold.value = current.faceMatchThreshold.coerceIn(0.20f, 0.90f)
        binding.matchThresholdLabel.text = getString(
            R.string.match_threshold_format,
            (current.faceMatchThreshold * 100f).roundToInt()
        )
        binding.sliderMatchThreshold.addOnChangeListener { _, value, _ ->
            settingsRepository.update { it.copy(faceMatchThreshold = value) }
            binding.matchThresholdLabel.text = getString(
                R.string.match_threshold_format,
                (value * 100f).roundToInt()
            )
        }

        binding.pickReferencePhotoButton.setOnClickListener {
            pickPhotoLauncher.launch("image/*")
        }

        binding.clearReferencePhotoButton.setOnClickListener {
            ReferenceFaceStorage.clear(this)
            refreshReferenceFaceUi()
            Toast.makeText(this, R.string.reference_face_none, Toast.LENGTH_SHORT).show()
        }
        refreshReferenceFaceUi()

        // 2. Video Quality
        val qualityMap = mapOf(
            R.id.chipQuality240 to VideoQuality.P240,
            R.id.chipQuality360 to VideoQuality.P360,
            R.id.chipQuality480 to VideoQuality.P480,
            R.id.chipQuality720 to VideoQuality.P720,
            R.id.chipQuality1080 to VideoQuality.P1080
        )
        binding.chipGroupQuality.check(
            qualityMap.entries.firstOrNull { it.value == current.videoQuality }?.key
                ?: R.id.chipQuality1080
        )
        binding.chipGroupQuality.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val quality = qualityMap[checkedId] ?: return@setOnCheckedStateChangeListener
            settingsRepository.update { it.copy(videoQuality = quality) }
            refreshSectionPreviews()
        }

        // 3. FPS
        val fpsMap = mapOf(
            R.id.chipFps24 to VideoFps.FPS_24,
            R.id.chipFps30 to VideoFps.FPS_30,
            R.id.chipFps60 to VideoFps.FPS_60
        )
        binding.chipGroupFps.check(
            fpsMap.entries.firstOrNull { it.value == current.fps }?.key ?: R.id.chipFps30
        )
        binding.chipGroupFps.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val fps = fpsMap[checkedId] ?: return@setOnCheckedStateChangeListener
            settingsRepository.update { it.copy(fps = fps) }
            refreshSectionPreviews()
        }

        // 4. Codec
        binding.radioGroupCodec.check(
            if (current.codec == VideoCodecOption.H264_AVC) R.id.radioCodecH264
            else R.id.radioCodecHevc
        )
        binding.radioGroupCodec.setOnCheckedChangeListener { _, checkedId ->
            val codec = if (checkedId == R.id.radioCodecH264) {
                VideoCodecOption.H264_AVC
            } else {
                VideoCodecOption.HEVC_PREFERRED
            }
            settingsRepository.update { it.copy(codec = codec) }
            refreshSectionPreviews()
        }

        // 5. Segment Split Interval
        val intervalMap = mapOf(
            R.id.chipInterval1m to SegmentInterval.MIN_1,
            R.id.chipInterval5m to SegmentInterval.MIN_5,
            R.id.chipInterval10m to SegmentInterval.MIN_10,
            R.id.chipInterval15m to SegmentInterval.MIN_15,
            R.id.chipInterval30m to SegmentInterval.MIN_30,
            R.id.chipIntervalUnlimited to SegmentInterval.UNLIMITED
        )
        binding.chipGroupInterval.check(
            intervalMap.entries.firstOrNull { it.value == current.segmentInterval }?.key
                ?: R.id.chipInterval5m
        )
        binding.chipGroupInterval.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val interval = intervalMap[checkedId] ?: return@setOnCheckedStateChangeListener
            settingsRepository.update { it.copy(segmentInterval = interval) }
            refreshSectionPreviews()
        }

        // 6. Audio Source
        val audioMap = mapOf(
            R.id.chipAudioOff to AudioSourceOption.OFF,
            R.id.chipAudioMic to AudioSourceOption.MIC,
            R.id.chipAudioDevice to AudioSourceOption.DEVICE
        )
        binding.chipGroupAudio.check(
            audioMap.entries.firstOrNull { it.value == current.audioSource }?.key
                ?: R.id.chipAudioMic
        )
        binding.chipGroupAudio.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val audio = audioMap[checkedId] ?: return@setOnCheckedStateChangeListener
            settingsRepository.update { it.copy(audioSource = audio) }
            refreshSectionPreviews()
        }

        // 7. Screen Lock & Low-Storage Alarm
        binding.switchKeepOnScreenLock.isChecked = current.keepRecordingOnScreenLock
        binding.switchKeepOnScreenLock.setOnCheckedChangeListener { _, isChecked ->
            settingsRepository.update { it.copy(keepRecordingOnScreenLock = isChecked) }
            refreshSectionPreviews()
        }

        binding.switchLowStorageAlarm.isChecked = current.lowStorageAlarmEnabled
        binding.switchLowStorageAlarm.setOnCheckedChangeListener { _, isChecked ->
            settingsRepository.update { it.copy(lowStorageAlarmEnabled = isChecked) }
            refreshSectionPreviews()
        }
    }

    private fun refreshReferenceFaceUi() {
        val thumb = ReferenceFaceStorage.loadReferenceBitmap(this)
        if (thumb != null) {
            binding.referenceFaceThumb.setImageBitmap(thumb)
            val extractor = FaceEmbeddingExtractor(this)
            val engine = if (extractor.isUsingTfliteModel) "TFLite" else "Fallback"
            extractor.close()
            binding.referenceFaceStatusText.text = getString(R.string.reference_face_ready, engine)
            binding.clearReferencePhotoButton.visibility = View.VISIBLE
        } else {
            binding.referenceFaceThumb.setImageResource(android.R.drawable.ic_menu_myplaces)
            binding.referenceFaceStatusText.setText(R.string.reference_face_none)
            binding.clearReferencePhotoButton.visibility = View.GONE
        }
    }

    private fun updateTorchControlState() {
        val current = settingsRepository.current()
        val allowTorch = current.cameraMode != CameraMode.FRONT
        binding.switchTorch.isEnabled = allowTorch
        binding.switchTorch.isChecked = allowTorch && current.torchEnabled
        binding.torchHelperText.setText(
            if (allowTorch) R.string.setting_torch_helper
            else R.string.setting_torch_disabled_front
        )
    }

    private fun refreshSectionPreviews() {
        val s = settingsRepository.current()
        val flashLabel = if (s.cameraMode != CameraMode.FRONT && s.torchEnabled) "Flash On" else "Flash Off"
        val faceLabel = if (s.faceDetectionEnabled) "Face On" else "Face Off"
        val bodyLabel = if (s.bodyDetectionEnabled) "Pose On" else "Pose Off"
        val filterLabel = CameraFilter.fromId(s.selectedFilter).label
        binding.cameraSectionPreview.text =
            "Active: ${s.cameraMode.label} · $flashLabel · $faceLabel · $bodyLabel · $filterLabel"

        val codecLabel = if (s.codec == VideoCodecOption.HEVC_PREFERRED) "H.265 Preferred" else "H.264"
        binding.videoSectionPreview.text =
            "Active: ${s.videoQuality.label.substringBefore(" ")} · ${s.fps.label} · $codecLabel"

        val lockLabel = if (s.keepRecordingOnScreenLock) "Screen-Lock On" else "Screen-Lock Off"
        binding.recordingSectionPreview.text =
            "Active: ${s.segmentInterval.label} · ${s.audioSource.label.substringBefore(" (")} · $lockLabel"
    }

    private fun inspectDeviceCapabilities() {
        val hevcSupported = SettingsRepository.isHevcEncoderSupported()
        binding.codecCapabilityNote.setText(
            if (hevcSupported) R.string.capability_hevc_supported
            else R.string.capability_hevc_fallback
        )

        val hasConcurrentFeature =
            packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_CONCURRENT)

        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                val concurrentCount = provider.availableConcurrentCameraInfos.size
                binding.dualCameraCapabilityNote.setText(
                    if (hasConcurrentFeature && concurrentCount > 0) {
                        R.string.capability_dual_supported
                    } else {
                        R.string.capability_dual_fallback
                    }
                )

                val backInfo = provider.availableCameraInfos.firstOrNull {
                    it.lensFacing == CameraSelector.LENS_FACING_BACK
                }
                if (backInfo != null) {
                    val maxZoom = backInfo.zoomState.value?.maxZoomRatio
                    if (maxZoom != null && maxZoom > 1.0f) {
                        binding.zoomInfoText.text =
                            getString(R.string.setting_zoom_info_format, maxZoom)
                    }

                    val qualities = Recorder.getVideoCapabilities(backInfo)
                        .getSupportedQualities(DynamicRange.SDR)
                        .map { qualityLabel(it) }
                    binding.qualityCapabilityNote.text = getString(
                        R.string.capability_qualities_format,
                        qualities.joinToString(", ")
                    )
                }
            } catch (_: Exception) {
                binding.dualCameraCapabilityNote.setText(R.string.capability_dual_fallback)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun qualityLabel(quality: Quality): String = when (quality) {
        Quality.UHD -> "2160p"
        Quality.FHD -> "1080p"
        Quality.HD -> "720p"
        Quality.SD -> "480p/360p"
        Quality.LOWEST -> "240p"
        else -> quality.toString()
    }
}
