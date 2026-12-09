# Troubleshooting Guide

## 1. Recording stops when the screen turns off
- **Battery Optimization**: Some OEMs (Xiaomi MIUI/HyperOS, Samsung OneUI, Oppo/Realme, Vivo) aggressively kill background services. Go to **Android Settings -> Apps -> Continuous Video Recorder -> Battery** and set it to **Unrestricted**.
- **Notification Permission**: Ensure **Notifications** permission is granted on Android 13+, otherwise the Foreground Service cannot display its ongoing status notification.
- **Settings Check**: Confirm **Keep Recording on Screen Lock** is enabled in the app's Settings.

## 2. "Dual camera not supported" notice appears
- Concurrent front + back camera streaming requires hardware and HAL support (`availableConcurrentCameraInfos`). Many budget or mid-range devices only support one physical camera stream at a time. The app automatically falls back to single camera mode so recording continues uninterrupted.

## 3. Expression / 478-Landmark Face Mode falls back to standard Face Detection
- MediaPipe 478-point landmark mode requires the `face_landmarker.task` model file placed in `app/src/main/assets/face_landmarker.task` (or app-local model storage). If missing, the app safely falls back to ML Kit Face Detection without crashing.

## 4. Reference Photo Faceover says "No face detected"
- Choose a well-lit, front-facing photo where the entire face (eyes, nose, mouth) is clearly visible and not heavily cropped or rotated upside down.
- If matching is too strict under dim lighting, lower the **Similarity Threshold** slider in Settings (e.g., `0.45`–`0.50`) or enable **Always Overlay on Any Detected Face (Test Match)** to verify alignment.

## 5. Filter or Face Overlay does not appear in saved `.mp4` on a specific phone
- Certain older GPUs or OEM camera HALs reject CameraX `CameraEffect` alongside `VideoCapture` + `ImageAnalysis`. When this occurs, the app automatically falls back to preview-only rendering so your `.mp4` file still saves cleanly without corruption.

## 6. Device Sound (Playback Capture) has no audio
- Android 10+ allows apps (like games or browsers) to block internal audio capture (`ALLOW_CAPTURE_BY_NONE`). Protected/DRM apps (Netflix, Spotify, etc.) also mute playback capture at the OS level. Switch Audio Source to **Mic Sound** if internal capture is blocked by the target app.

## 7. Build fails with Java version error
- This project targets **Java 17** (`compileSdk 35`, Gradle 9.x / AGP `8.7.2`). Ensure `JAVA_HOME` points to JDK 17 or JDK 21 (such as Android Studio's bundled JBR) when building from the command line.
