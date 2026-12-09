package com.example.continuousrecorder.settings

import androidx.camera.video.Quality

/**
 * Supported camera selection and dual-camera layout modes.
 */
enum class CameraMode(val label: String) {
    BACK("Back Camera"),
    FRONT("Front Camera"),
    DUAL_FRONT_SMALL_BACK_LARGE("Dual: Front Small / Back Large"),
    DUAL_BACK_SMALL_FRONT_LARGE("Dual: Back Small / Front Large"),
    DUAL_HALF_HALF("Dual: Half-Half (Split)");

    val isDual: Boolean
        get() = this == DUAL_FRONT_SMALL_BACK_LARGE ||
            this == DUAL_BACK_SMALL_FRONT_LARGE ||
            this == DUAL_HALF_HALF
}

/**
 * Supported video resolution presets mapped to CameraX [Quality] with safe fallback.
 */
enum class VideoQuality(val label: String, val cameraXQuality: Quality) {
    P240("240p (Lowest)", Quality.LOWEST),
    P360("360p (SD)", Quality.SD),
    P480("480p (SD)", Quality.SD),
    P720("720p (HD)", Quality.HD),
    P1080("1080p (Full HD)", Quality.FHD)
}

/**
 * Target frame rate options.
 */
enum class VideoFps(val label: String, val fps: Int) {
    FPS_24("24 fps", 24),
    FPS_30("30 fps", 30),
    FPS_60("60 fps", 60)
}

/**
 * Segment split interval options.
 */
enum class SegmentInterval(val label: String, val durationMs: Long?) {
    MIN_1("1 min", 1L * 60_000L),
    MIN_5("5 min (Default)", 5L * 60_000L),
    MIN_10("10 min", 10L * 60_000L),
    MIN_15("15 min", 15L * 60_000L),
    MIN_30("30 min", 30L * 60_000L),
    UNLIMITED("Unlimited (No Split)", null)
}

/**
 * Audio capture source options.
 */
enum class AudioSourceOption(val label: String) {
    OFF("Off (Silent)"),
    MIC("Mic Sound"),
    DEVICE("Device Sound (Playback Capture)")
}

/**
 * Video codec preference.
 */
enum class VideoCodecOption(val label: String) {
    HEVC_PREFERRED("H.265 (HEVC) Preferred (Fallback H.264)"),
    H264_AVC("H.264 (AVC)")
}

/**
 * Real-time camera color filter presets.
 */
enum class CameraFilter(val id: String, val label: String) {
    NONE("NONE", "Normal"),
    GRAYSCALE("GRAYSCALE", "B&W"),
    SEPIA("SEPIA", "Warm Vintage"),
    HIGH_CONTRAST("HIGH_CONTRAST", "Vivid"),
    NIGHT_BOOST("NIGHT_BOOST", "Night Boost"),
    COOL_TONE("COOL_TONE", "Cool Tone");

    companion object {
        fun fromId(id: String?): CameraFilter =
            entries.firstOrNull { it.id == id } ?: NONE
    }
}

/**
 * Complete persisted configuration for continuous video recording.
 */
data class RecordingSettings(
    val cameraMode: CameraMode = CameraMode.BACK,
    val videoQuality: VideoQuality = VideoQuality.P1080,
    val fps: VideoFps = VideoFps.FPS_30,
    val segmentInterval: SegmentInterval = SegmentInterval.MIN_5,
    val audioSource: AudioSourceOption = AudioSourceOption.MIC,
    val torchEnabled: Boolean = false,
    val codec: VideoCodecOption = VideoCodecOption.HEVC_PREFERRED,
    val keepRecordingOnScreenLock: Boolean = true,
    val lowStorageAlarmEnabled: Boolean = true,
    val faceDetectionEnabled: Boolean = false,
    val bodyDetectionEnabled: Boolean = false,
    val selectedFilter: String = CameraFilter.NONE.id,
    val faceMatchEnabled: Boolean = false,
    val faceMatchOverlayEnabled: Boolean = false,
    val alwaysOverlayOnAnyFace: Boolean = false,
    val faceMatchThreshold: Float = 0.50f,
    val expressionFaceModeEnabled: Boolean = false,
    val showExpressionDebugMesh: Boolean = false
)
