# Technical Architecture

## Package Structure (`com.example.continuousrecorder`)

- **`service/`**
  - `RecordingService.kt`: Foreground `LifecycleService` (`foregroundServiceType="camera"`). Owns `ProcessCameraProvider`, `VideoCapture<Recorder>`, `Preview`, `ImageAnalysis`, `CameraEffect` (`GlColorFilterProcessor`), `VideoSegmentManager`, and `StateFlow` UI state (`recordingState`, `filterState`, `visionState`, `notice`).
- **`ui/`**
  - `MainActivity.kt`: Live viewfinder (`PreviewView`), pinch-to-zoom gesture handling, auto-hiding HUD controller, quick-action AI/filter chips, and service binding.
  - `SettingsActivity.kt`: Grouped Material 3 settings UI with edge-to-edge WindowInsets handling, reference photo picker (`ActivityResultContracts.GetContent`), and immediate persistence.
  - `RecordedFilesActivity.kt` & `RecordedVideosAdapter.kt`: Lists saved `.mp4` segments from `MediaStore` with play, share (`FileProvider`/`MediaStore` URI), and delete actions.
- **`settings/`**
  - `RecordingSettings.kt`: Immutable data model and enums (`CameraMode`, `VideoQuality`, `VideoFps`, `SegmentInterval`, `AudioSourceOption`, `VideoCodecOption`, `CameraFilter`).
  - `SettingsRepository.kt`: Thread-safe singleton backed by `SharedPreferences` using synchronous `.commit()` and `StateFlow` updates to prevent stale defaults on activity transitions.
- **`storage/`**
  - `VideoSegmentManager.kt`: Manages `MediaStoreOutputOptions` (`Movies/ContinuousRecorder/`), segment rotation timers, and storage space monitoring.
  - `RecordedFilesRepository.kt`: Queries and deletes app-recorded `.mp4` entries via `ContentResolver`.
- **`audio/`**
  - `DeviceAudioCaptureManager.kt`: Handles `AudioPlaybackCaptureConfiguration` for internal device audio capture when permitted by Android 10+ and target apps.
- **`vision/`**
  - `GlColorFilterProcessor.kt`: OpenGL ES 2.0 `SurfaceProcessor` for CameraX `CameraEffect(PREVIEW or VIDEO_CAPTURE)`. Executes rendering strictly on `glExecutor` to prevent `EGL_BAD_ACCESS` across Activity lifecycles, applying 4x4 color matrices and feathered 2D reference face compositing directly into preview and `.mp4` frames.
  - `VisionAnalyzer.kt`: Unified `ImageAnalysis.Analyzer` (`STRATEGY_KEEP_ONLY_LATEST`) coordinating ML Kit Face Detection, ML Kit Pose Detection, and `FaceEmbeddingExtractor` cosine similarity matching.
  - `MediaPipeFaceLandmarkerProcessor.kt`: Optional MediaPipe Tasks Vision (`RunningMode.LIVE_STREAM`) 478-point 3D Face Landmarker extracting blendshapes and 3D transformation matrices (`yaw`, `pitch`, `roll`), with automatic fallback to `VisionAnalyzer` if `face_landmarker.task` is absent.
  - `ReferenceFaceStorage.kt`: Saves and loads cropped/feathered reference face bitmaps and normalized embeddings in `filesDir/reference_face/` with defensive OOM/corruption guards.
  - `FaceEmbeddingExtractor.kt`: Extracts normalized face feature vectors using TensorFlow Lite MobileFaceNet (when available) or deterministic spatial/color fallback features.
  - `FaceOverlayView.kt` & `PoseOverlayView.kt`: Hardware-accelerated overlay views aligned to `PreviewView` (`FILL_CENTER` scaling + front-camera mirroring) with feathered oval face rendering and skeleton drawing.
- **`util/`**
  - `PermissionHelper.kt`: Runtime permission checks for `CAMERA`, `RECORD_AUDIO`, `POST_NOTIFICATIONS`, and media access.

---

## CameraX Pipeline & Fallbacks

1. **Single-Camera Mode (`BACK` / `FRONT`)**:
   - Binds `Preview` + `VideoCapture<Recorder>` (+ `ImageAnalysis` when Face/Body/Expression/Match is enabled).
   - Attaches `GlColorFilterProcessor` via `UseCaseGroup` `CameraEffect` when a color filter or face overlay recording is active.
   - If hardware/driver throws on `CameraEffect` or runtime EGL fails, `RecordingService` automatically rebinds without `CameraEffect`, preserves `Preview` and `VideoCapture`, and emits an auto-dismissing 4-second notice.
2. **Concurrent Dual Mode**:
   - Checks `cameraProvider.availableConcurrentCameraInfos` before binding.
   - Falls back to single camera with a transient notice if the device does not support concurrent cameras.
   - Skips `ImageAnalysis` and `CameraEffect` in dual mode to stay within hardware stream limits.
