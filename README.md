# Off-Lock-Screen Continuous Video Recorder (Android / Kotlin / CameraX)

An Android application built with **Kotlin**, **CameraX 1.5.0**, and a **Dark-First Material 3** design system for continuous video recording that:
- **Auto-starts recording on app launch** once required permissions are granted
- **Continues recording when the screen locks or turns off** via an Android Foreground `LifecycleService` (`WakeLock` + persistent notification)
- **Splits and saves video segments automatically** (`1`, `5` [default], `10`, `15`, `30 min`, or `Unlimited`) to `Movies/ContinuousRecorder/`
- **Supports Single & Concurrent Dual Camera modes** (`Back`, `Front`, `Dual: Front Small / Back Large`, `Dual: Back Small / Front Large`, `Dual: Half-Half`) using CameraX `ConcurrentCamera` + `CompositionSettings` with automatic hardware fallback
- **Provides full recording controls & file management:** Resolution (`240p`–`1080p`), FPS (`24`/`30`/`60`), Codec (`H.265 HEVC` preferred / `H.264 AVC` fallback), Audio (`Off` / `Mic` / `Device Sound` via `AudioPlaybackCaptureConfiguration`), Back-Camera Torch, Two-Finger Pinch-to-Zoom, Low-Storage Loud Alarm (`50 MB` threshold), and a **Recorded Files** library (Play, Share, Delete)

---

## Documentation

| Guide | Who It's For |
|---|---|
| [HOWTOUSE.md](HOWTOUSE.md) | **Everyone (non-technical step-by-step guide):** installing the APK, granting permissions, using quick toggles, Settings, pinch-to-zoom, screen-off recording, managing saved videos, and battery tips. |
| [TROUBLESHOOTING.md](TROUBLESHOOTING.md) | Fixes for install blocks, permissions, OEM battery killing, dual-camera/codec fallbacks, Device Sound capture, low-storage alarm, and BlueStacks notes. |
| [PRIVACY_POLICY.md](PRIVACY_POLICY.md) | Plain-language Privacy Policy (100% offline, no analytics, no internet permission). |
| [PLAY_STORE_GUIDE.md](PLAY_STORE_GUIDE.md) | Developer checklist for changing `applicationId`, signing an `.aab`, Play Policy compliance, and publishing to Google Play. |

---

## Architecture

Single-module (`:app`) Android project using **Gradle Kotlin DSL**, **Version Catalog** (`gradle/libs.versions.toml`), `minSdk 26`, `targetSdk 35`, `compileSdk 35`.

```text
.
├── .gitignore
├── HOWTOUSE.md
├── PLAY_STORE_GUIDE.md
├── PRIVACY_POLICY.md
├── README.md
├── TROUBLESHOOTING.md
├── build.gradle.kts
├── gradle.properties
├── gradlew / gradlew.bat
├── settings.gradle.kts
├── gradle/
│   ├── libs.versions.toml
│   └── wrapper/
└── app/
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/example/continuousrecorder/
        │   ├── audio/
        │   │   └── DeviceAudioCaptureManager.kt
        │   ├── service/
        │   │   └── RecordingService.kt
        │   ├── settings/
        │   │   ├── RecordingSettings.kt
        │   │   └── SettingsRepository.kt
        │   ├── storage/
        │   │   ├── RecordedFilesRepository.kt
        │   │   └── VideoSegmentManager.kt
        │   ├── ui/
        │   │   ├── MainActivity.kt
        │   │   ├── RecordedFilesActivity.kt
        │   │   ├── RecordedVideosAdapter.kt
        │   │   └── SettingsActivity.kt
        │   └── util/
        │       └── PermissionHelper.kt
        └── res/
            ├── color/ (chip selectors)
            ├── drawable/ (elevated panels, pills, live dot, launcher icon)
            ├── layout/ (activity_main, activity_settings, activity_recorded_files, item_recorded_video)
            ├── mipmap-anydpi-v26/
            ├── values/ (colors, dimens, strings, styles, themes)
            └── xml/file_paths.xml
```

---

## Permissions

Declared in `app/src/main/AndroidManifest.xml`:

| Permission | Purpose | Notes |
|---|---|---|
| `CAMERA` | Capture video frames via CameraX. | Runtime (API 23+). |
| `RECORD_AUDIO` | Capture microphone audio alongside video. | Runtime (API 23+). |
| `FOREGROUND_SERVICE` | Keep `RecordingService` alive in background / screen-off. | Normal permission. |
| `FOREGROUND_SERVICE_CAMERA` | Required for camera usage in a foreground service. | Android 14+ (API 34+). |
| `FOREGROUND_SERVICE_MEDIA_PROJECTION` | Required when `Device Sound` (`AudioPlaybackCapture`) is active. | Android 14+ (API 34+). |
| `POST_NOTIFICATIONS` | Display ongoing recording & low-storage alarm notifications. | Runtime on Android 13+ (API 33+). |
| `WAKE_LOCK` | Keep CPU awake during screen-off recording. | Normal permission. |
| `READ_MEDIA_VIDEO` | Read shared video files in `RecordedFilesActivity` if needed. | Runtime on Android 13+ (API 33+). |
| `WRITE_EXTERNAL_STORAGE` | Save videos to `Movies/ContinuousRecorder/` on legacy Android. | `maxSdkVersion="28"` (API 29+ uses `MediaStore`). |

---

## Setup Instructions (Developers)

1. **Clone the repository:**
   ```bash
   git clone https://github.com/rajkotpodman/off-lock-screen-video-recording.git
   cd off-lock-screen-video-recording
   ```
2. **Build Debug / Release APKs:**
   ```bash
   ./gradlew :app:assembleDebug
   ./gradlew :app:assembleRelease
   ```
3. **Run on a physical Android device** (recommended for hardware camera, `ConcurrentCamera`, HEVC encoding, and screen-lock verification).
