# Continuous Video Recorder (Android / Kotlin / CameraX)

An Android application built with **Kotlin** and **CameraX** for continuous video recording that:
- **Auto-starts recording on app launch**
- **Continues recording when the screen locks or turns off** via an Android Foreground `LifecycleService`
- **Splits and saves video files every 5 minutes** to `Movies/ContinuousRecorder/`

## Documentation

| Guide | Who It's For |
|---|---|
| [HOWTOUSE.md](HOWTOUSE.md) | **Everyone (non-technical step-by-step guide):** downloading the APK, installing, granting permissions, screen-off recording, finding saved videos, and battery tips. |
| [TROUBLESHOOTING.md](TROUBLESHOOTING.md) | Fixes for common issues (installation blocked, permissions, OEM battery killing, low storage, BlueStacks notes). |
| [PRIVACY_POLICY.md](PRIVACY_POLICY.md) | Plain-language Privacy Policy (100% offline, no data collection or internet permission). |
| [PLAY_STORE_GUIDE.md](PLAY_STORE_GUIDE.md) | Developer checklist for signing an `.aab`, Play Policy compliance, and publishing to Google Play. |

---

## Architecture

The project follows a single-module (`:app`) architecture using **Gradle Kotlin DSL** and a **Version Catalog** (`gradle/libs.versions.toml`).

```text
.
├── .gitignore
├── build.gradle.kts
├── gradle.properties
├── settings.gradle.kts
├── gradle/
│   └── libs.versions.toml
└── app/
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/example/continuousrecorder/
        │   ├── ui/
        │   │   └── MainActivity.kt
        │   ├── service/
        │   │   └── RecordingService.kt
        │   ├── storage/
        │   │   └── VideoSegmentManager.kt
        │   └── util/
        │       └── PermissionHelper.kt
        └── res/
            ├── layout/activity_main.xml
            └── values/
                ├── strings.xml
                └── themes.xml
```

### Core Components

| Component | Role |
|---|---|
| `MainActivity` | Entry point. Checks runtime permissions via `PermissionHelper` and automatically starts `RecordingService` on launch. |
| `RecordingService` | Extends `androidx.lifecycle.LifecycleService` and runs as a **Foreground Service** (`foregroundServiceType="camera"`). Because CameraX `VideoCapture` binds to the service's `Lifecycle` rather than the Activity's, recording survives screen lock, screen off, and app minimization. |
| `VideoSegmentManager` | Manages the 5-minute (`300,000 ms`) rotation schedule, timestamped `.mp4` naming, `MediaStore` / file output configuration, and available storage checks. |
| `PermissionHelper` | Centralizes API-level-aware runtime permission requirements. |

---

## Permissions

Declared in `app/src/main/AndroidManifest.xml`:

| Permission | Purpose | API Level Notes |
|---|---|---|
| `CAMERA` | Capture video frames via CameraX. | Runtime permission (API 23+). |
| `RECORD_AUDIO` | Capture audio alongside video. | Runtime permission (API 23+). |
| `FOREGROUND_SERVICE` | Keep `RecordingService` alive in the background / screen-off state. | Normal permission. |
| `FOREGROUND_SERVICE_CAMERA` | Required to use the camera from a foreground service on Android 14+. | Required on API 34+. |
| `POST_NOTIFICATIONS` | Display the persistent foreground recording notification. | Runtime permission on Android 13+ (API 33+). |
| `WAKE_LOCK` | Keep CPU awake during screen-off recording if needed. | Normal permission. |
| `READ_MEDIA_VIDEO` | Read/list shared video files on Android 13+ if needed outside app-owned `MediaStore` entries. | Runtime permission on API 33+. |
| `WRITE_EXTERNAL_STORAGE` | Save videos to shared storage on legacy Android versions. | Scoped to `maxSdkVersion="28"` (API 29+ uses `MediaStore`). |

---

## 5-Minute Segment Rotation

To prevent single massive video files and protect against data loss if the device powers off unexpectedly, `VideoSegmentManager` splits recordings into **5-minute segments** (`SEGMENT_DURATION_MS = 5 * 60 * 1000L`):

1. **Start Segment:** `RecordingService` binds `VideoCapture` and starts a CameraX `Recording` using `MediaStoreOutputOptions` (API 29+) targeting `Movies/ContinuousRecorder/` with a timestamped filename (e.g., `REC_20261204_181500.mp4`).
2. **Timer / Rotation:** A coroutine timer in `RecordingService` / `VideoSegmentManager` waits `5 minutes`, then calls `stop()` on the active `Recording`.
3. **Seamless Next Segment:** Once the current segment finalizes (or immediately upon rotation trigger), a new `PendingRecording` is started with a fresh timestamped output target.
4. **Storage Safety:** Before starting each new segment, `VideoSegmentManager` can verify sufficient free space (and optionally prune the oldest segments if a storage cap is configured).

---

## Setup Instructions

### Prerequisites
- **Android Studio** Ladybug (2024.2.1) or newer
- **JDK 17**
- **Android SDK** with `compileSdk 35` (`minSdk 26`, `targetSdk 35`)
- A **physical Android device** (recommended for testing CameraX video capture and screen-off foreground service behavior)

### Getting Started
1. **Clone the repository:**
   ```bash
   git clone <your-repo-url>
   cd android-video-recording-any-time
   ```
2. **Open in Android Studio:**
   - Select **File > Open** and choose the project root directory.
   - Allow Android Studio to sync Gradle and download dependencies declared in `gradle/libs.versions.toml`.
3. **Implement CameraX Logic:**
   - Complete the `TODO`s in `MainActivity.kt`, `RecordingService.kt`, `VideoSegmentManager.kt`, and `PermissionHelper.kt`.
4. **Build & Run:**
   - Connect a physical Android device with USB debugging enabled and run the `app` configuration.
