package com.example.continuousrecorder.settings

import android.content.Context
import android.content.SharedPreferences
import android.media.MediaCodecList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists [RecordingSettings] cleanly in [SharedPreferences] and exposes a reactive [StateFlow].
 */
class SettingsRepository(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadFromPrefs())
    val settings: StateFlow<RecordingSettings> = _settings.asStateFlow()

    fun current(): RecordingSettings = _settings.value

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
            lowStorageAlarmEnabled = prefs.getBoolean(KEY_LOW_STORAGE_ALARM, true)
        )
    }

    private fun saveToPrefs(settings: RecordingSettings) {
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
            .apply()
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
