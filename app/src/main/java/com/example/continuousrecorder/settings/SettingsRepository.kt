package com.example.continuousrecorder.settings

import android.content.Context
import android.content.SharedPreferences
import android.media.MediaCodecList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Thread-safe singleton repository persisting [RecordingSettings] synchronously in
 * [SharedPreferences] and exposing a shared reactive [StateFlow] across all Activities
 * and [com.example.continuousrecorder.service.RecordingService].
 */
class SettingsRepository private constructor(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadFromPrefs())
    val settings: StateFlow<RecordingSettings> = _settings.asStateFlow()

    fun current(): RecordingSettings = _settings.value

    @Synchronized
    fun update(transform: (RecordingSettings) -> RecordingSettings) {
        val updated = transform(_settings.value)
        saveToPrefs(updated)
        _settings.value = updated
    }

    private fun loadFromPrefs(): RecordingSettings {
        return RecordingSettings(
            cameraMode = enumValueOrDefault(
                prefs.getString(KEY_CAMERA_MODE, null),
                CameraMode.BACK
            ),
            videoQuality = enumValueOrDefault(
                prefs.getString(KEY_VIDEO_QUALITY, null),
                VideoQuality.P1080
            ),
            fps = enumValueOrDefault(
                prefs.getString(KEY_FPS, null),
                VideoFps.FPS_30
            ),
            segmentInterval = enumValueOrDefault(
                prefs.getString(KEY_SEGMENT_INTERVAL, null),
                SegmentInterval.MIN_5
            ),
            audioSource = enumValueOrDefault(
                prefs.getString(KEY_AUDIO_SOURCE, null),
                AudioSourceOption.MIC
            ),
            torchEnabled = prefs.getBoolean(KEY_TORCH_ENABLED, false),
            codec = enumValueOrDefault(
                prefs.getString(KEY_CODEC, null),
                VideoCodecOption.HEVC_PREFERRED
            ),
            keepRecordingOnScreenLock = prefs.getBoolean(KEY_KEEP_ON_SCREEN_LOCK, true),
            lowStorageAlarmEnabled = prefs.getBoolean(KEY_LOW_STORAGE_ALARM, true),
            faceDetectionEnabled = prefs.getBoolean(KEY_FACE_DETECTION, false),
            bodyDetectionEnabled = prefs.getBoolean(KEY_BODY_DETECTION, false),
            selectedFilter = prefs.getString(KEY_SELECTED_FILTER, CameraFilter.NONE.id)
                ?: CameraFilter.NONE.id,
            faceMatchEnabled = prefs.getBoolean(KEY_FACE_MATCH_ENABLED, false),
            faceMatchOverlayEnabled = prefs.getBoolean(KEY_FACE_MATCH_OVERLAY, false),
            alwaysOverlayOnAnyFace = prefs.getBoolean(KEY_ALWAYS_OVERLAY_TEST, false),
            faceMatchThreshold = prefs.getFloat(KEY_FACE_MATCH_THRESHOLD, 0.50f)
                .coerceIn(0.20f, 0.90f),
            expressionFaceModeEnabled = prefs.getBoolean(KEY_EXPRESSION_FACE_MODE, false),
            showExpressionDebugMesh = prefs.getBoolean(KEY_SHOW_EXPRESSION_DEBUG, false)
        )
    }

    private fun saveToPrefs(settings: RecordingSettings) {
        // Use commit() so immediate Activity/Service transitions never read stale values
        prefs.edit()
            .putString(KEY_CAMERA_MODE, settings.cameraMode.name)
            .putString(KEY_VIDEO_QUALITY, settings.videoQuality.name)
            .putString(KEY_FPS, settings.fps.name)
            .putString(KEY_SEGMENT_INTERVAL, settings.segmentInterval.name)
            .putString(KEY_AUDIO_SOURCE, settings.audioSource.name)
            .putBoolean(KEY_TORCH_ENABLED, settings.torchEnabled)
            .putString(KEY_CODEC, settings.codec.name)
            .putBoolean(KEY_KEEP_ON_SCREEN_LOCK, settings.keepRecordingOnScreenLock)
            .putBoolean(KEY_LOW_STORAGE_ALARM, settings.lowStorageAlarmEnabled)
            .putBoolean(KEY_FACE_DETECTION, settings.faceDetectionEnabled)
            .putBoolean(KEY_BODY_DETECTION, settings.bodyDetectionEnabled)
            .putString(KEY_SELECTED_FILTER, settings.selectedFilter)
            .putBoolean(KEY_FACE_MATCH_ENABLED, settings.faceMatchEnabled)
            .putBoolean(KEY_FACE_MATCH_OVERLAY, settings.faceMatchOverlayEnabled)
            .putBoolean(KEY_ALWAYS_OVERLAY_TEST, settings.alwaysOverlayOnAnyFace)
            .putFloat(KEY_FACE_MATCH_THRESHOLD, settings.faceMatchThreshold)
            .putBoolean(KEY_EXPRESSION_FACE_MODE, settings.expressionFaceModeEnabled)
            .putBoolean(KEY_SHOW_EXPRESSION_DEBUG, settings.showExpressionDebugMesh)
            .commit()
    }

    private inline fun <reified T : Enum<T>> enumValueOrDefault(name: String?, default: T): T {
        if (name == null) return default
        return runCatching { enumValueOf<T>(name) }.getOrDefault(default)
    }

    companion object {
        private const val PREFS_NAME = "continuous_recorder_settings"

        private const val KEY_CAMERA_MODE = "camera_mode"
        private const val KEY_VIDEO_QUALITY = "video_quality"
        private const val KEY_FPS = "fps"
        private const val KEY_SEGMENT_INTERVAL = "segment_interval"
        private const val KEY_AUDIO_SOURCE = "audio_source"
        private const val KEY_TORCH_ENABLED = "torch_enabled"
        private const val KEY_CODEC = "codec"
        private const val KEY_KEEP_ON_SCREEN_LOCK = "keep_on_screen_lock"
        private const val KEY_LOW_STORAGE_ALARM = "low_storage_alarm"
        private const val KEY_FACE_DETECTION = "face_detection_enabled"
        private const val KEY_BODY_DETECTION = "body_detection_enabled"
        private const val KEY_SELECTED_FILTER = "selected_filter"
        private const val KEY_FACE_MATCH_ENABLED = "face_match_enabled"
        private const val KEY_FACE_MATCH_OVERLAY = "face_match_overlay"
        private const val KEY_ALWAYS_OVERLAY_TEST = "always_overlay_test"
        private const val KEY_FACE_MATCH_THRESHOLD = "face_match_threshold"
        private const val KEY_EXPRESSION_FACE_MODE = "expression_face_mode"
        private const val KEY_SHOW_EXPRESSION_DEBUG = "show_expression_debug_mesh"

        @Volatile
        private var instance: SettingsRepository? = null

        fun getInstance(context: Context): SettingsRepository {
            return instance ?: synchronized(this) {
                instance ?: SettingsRepository(context.applicationContext).also { instance = it }
            }
        }

        /**
         * Returns true if the device exposes at least one video/hevc encoder.
         */
        fun isHevcEncoderSupported(): Boolean {
            return try {
                val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
                codecList.codecInfos.any { info ->
                    info.isEncoder && info.supportedTypes.any {
                        it.equals("video/hevc", ignoreCase = true)
                    }
                }
            } catch (_: Exception) {
                false
            }
        }
    }
}
