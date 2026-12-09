# Faceover Video Record Android App

A modern **Android Kotlin + CameraX** continuous video recording application with **screen-lock continuity**, **automatic segment rotation**, **dual-camera support**, **real-time OpenGL color filters**, **ML Kit Face & Body Pose detection**, and **Reference Photo Faceover (Face Match & Feathered Face Overlay)** composited live and into recorded `.mp4` videos.

---

## Key Features

- **Auto-Start Continuous Recording**: Automatically initializes CameraX and begins recording when required permissions are granted.
- **Screen-Lock Continuity**: Runs inside an Android Foreground Service (`foregroundServiceType="camera"`) with a persistent notification so recording continues when the screen turns off or locks.
- **Configurable Segment Rotation**: Splits and saves `.mp4` segments automatically every **1 min, 5 min (default), 10 min, 15 min, 30 min**, or **Unlimited** into `Movies/ContinuousRecorder/` via `MediaStore`.
- **Single & Concurrent Dual Camera Modes**:
  - Back Camera / Front Camera
  - Dual: Front Small / Back Large, Back Small / Front Large, Dual: Half-Half (on supported hardware via CameraX `ConcurrentCamera`, with automatic graceful fallback).
- **Video & Audio Controls**:
  - Resolutions: `240p`, `360p`, `480p`, `720p`, `1080p`
  - Frame rates: `24 fps`, `30 fps`, `60 fps`
  - Codecs: `H.265 (HEVC)` preferred with safe fallback to `H.264 (AVC)`
  - Audio: `Off`, `Mic Sound`, or `Device Sound (Playback Capture)` (Android 10+)
  - Torch/Flash toggle (Back camera) & smooth two-finger pinch-to-zoom with 1.0x reset chip.
- **Real-Time AI & Visual Tools**:
  - **GL Color Filters**: `Normal`, `B&W (Grayscale)`, `Warm Vintage (Sepia)`, `Vivid (High Contrast)`, `Night Boost`, `Cool Tone` — rendered via OpenGL ES 2.0 `CameraEffect` (`GlColorFilterProcessor`) into both preview and recorded `.mp4`.
  - **Face Detection**: Real-time ML Kit Face Detection with bounding boxes, landmarks, and live face count badge.
  - **Body Pose Detection**: Real-time ML Kit Pose Detection skeleton overlay (`PoseOverlayView`).
  - **Reference Photo Faceover (Face Match & Overlay)**: Pick a reference face photo from gallery, match live faces via on-device embeddings (TensorFlow Lite MobileFaceNet or lightweight fallback), and blend a soft-feathered, head-tilt-aligned face overlay onto both the live preview and recorded `.mp4` output.
  - **478-Point Expression Face Mode (Optional)**: MediaPipe Tasks Vision (`face_landmarker.task`) support for 478-point 3D landmarks, blendshapes (`eyeBlinkLeft`, `eyeBlinkRight`, `jawOpen`, etc.), and 3D head pose (`yaw`, `pitch`, `roll`) with automatic fallback to ML Kit if the model file is not present.
- **Auto-Hiding HUD**: Controls and status bars automatically fade out after inactivity to keep the viewfinder clean and re-appear immediately on tap.
- **Low-Storage Protection**: Periodic free-space monitoring with an optional continuous loud alarm and quick Stop Alarm control.
- **Recorded Files Manager**: Browse saved `.mp4` segments with total storage summary, play, share, and delete with confirmation.

---

## Documentation

- [How to Use Guide (Non-Technical User Manual)](HOWTOUSE.md)
- [Technical Architecture](ARCHITECTURE.md)
- [Troubleshooting Guide](TROUBLESHOOTING.md)
- [Google Play Store Publishing Guide](PLAY_STORE_GUIDE.md)
- [Privacy Policy](PRIVACY_POLICY.md)

---

## Tech Stack

- **Language**: Kotlin 2.0.21
- **Android SDK**: `minSdk 26` (Android 8.0) / `targetSdk 35` / `compileSdk 35`
- **Camera**: AndroidX CameraX `1.5.0` (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-video`, `camera-view`)
- **UI**: Material 3 dark-first design, ViewBinding, Edge-to-Edge WindowInsets
- **Async & Lifecycle**: Kotlin Coroutines `1.9.0`, `LifecycleService`
- **Vision & AI**:
  - ML Kit Face Detection `16.1.7`
  - ML Kit Pose Detection `18.0.0-beta5`
  - TensorFlow Lite `2.16.1`
  - MediaPipe Tasks Vision `0.10.21`

---

## Build & Setup

1. Clone this repository and open it in **Android Studio** (or use Gradle CLI with JDK 17/21).
2. *(Optional)* For 478-point MediaPipe expression mode, place `face_landmarker.task` in `app/src/main/assets/face_landmarker.task`. Without it, the app automatically falls back to ML Kit Face Detection.
3. Build the debug APK:
   ```bash
   ./gradlew :app:assembleDebug
   ```
4. Build the release APK:
   ```bash
   ./gradlew :app:assembleRelease
   ```
   Output APKs are generated under `app/build/outputs/apk/`.
