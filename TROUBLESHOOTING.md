# Troubleshooting Guide — Off-Lock-Screen Continuous Video Recorder

If something isn't working as expected, find your issue below and follow the steps.

---

## 1. "App not installed" or Blocked During Installation
- **Cause:** Android blocks installing `.apk` files from outside the Play Store by default.
- **Fix:**
  1. When prompted, tap **Settings** and enable **Allow from this source** for your browser or Files app.
  2. If Google Play Protect shows a warning, tap **More details > Install anyway**.
  3. Make sure your phone is running **Android 8.0 (API 26) or newer**.
  4. If you previously installed a differently signed version, uninstall the old app first, then install the new APK.

---

## 2. App Opens and Says "Permissions Required"
- **Fix:**
  1. Tap **Grant Permissions** in the center of the screen and choose **While using the app** (Camera & Microphone) and **Allow** (Notifications).
  2. If no popup appears, go to **Settings > Apps > Continuous Video Recorder > Permissions** and enable **Camera**, **Microphone**, and **Notifications**.

---

## 3. Recording Stops After Locking the Screen
- **Cause 1: "Keep Recording on Screen Lock" is turned OFF in Settings**
  - **Fix:** Tap the **Settings** gear icon → under **Recording & Storage**, turn **Keep Recording on Screen Lock** **ON** → tap **Apply & Return**.
- **Cause 2: Phone Battery Optimization**
  - Brands like Samsung, Xiaomi/Redmi, Oppo, Vivo, and Realme aggressively stop background apps when the screen is off.
  - **Fix:** Go to **Settings > Apps > Continuous Video Recorder > Battery** and set it to **Unrestricted** / **No restrictions**.
- **Cause 3: Swiping the App Out of Recent Apps or Opening Another Camera App**
  - **Fix:** Press **Home** or **Power** instead of swiping the app away, and avoid opening other camera apps while recording.

---

## 4. Dual Camera / 60 fps / H.265 (HEVC) Shows a Fallback Banner
- **Why:** Not all Android phones support hardware concurrent dual cameras (`FEATURE_CAMERA_CONCURRENT`), `60 fps` video, or `H.265 (HEVC)` in CameraX's SDR profile.
- **What happens:** The app **never crashes**—it automatically falls back to a supported camera/resolution/FPS/H.264 codec, shows a temporary yellow notice banner (which auto-hides after ~4.5 seconds or when tapped), and displays the actual active configuration in the top pill (e.g., `Back · 1920x1080 · 30fps · H.264`).

---

## 5. Device Sound (Internal Audio) Is Silent or Not Captured
- **Cause:** Android's `AudioPlaybackCaptureConfiguration` requires:
  1. **Android 10 (API 29) or newer**
  2. Accepting the **"Start recording or casting"** (`MediaProjection`) popup when prompted
  3. The playing app must allow playback capture (apps like Netflix, banking apps, or DRM players set `allowAudioPlaybackCapture="false"`, which produces silence).
- **Fix:** If you declined the popup, switch Audio to **Off** and back to **Device** (or tap **Start Recording**) to re-prompt, or use **Mic Sound**.

---

## 6. Loud Low-Storage Alarm Won't Stop
- **Why:** When free storage drops below **50 MB**, recording stops safely to prevent file corruption and plays a continuous alarm (if enabled in Settings).
- **Fix:** Tap **Stop Alarm** on the notification, on the main camera screen, or inside **Settings > Recording & Storage**, then delete old videos from **Recorded Files** to free space.

---

## 7. Running on BlueStacks / Android Emulators
- On **BlueStacks 5 (Android 9 / Pie64)**, the app installs, auto-starts `RecordingService` in the foreground, and keeps running when backgrounded.
- However, BlueStacks' emulated camera (`INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY`) does not deliver hardware H.264 keyframes without a properly configured virtual webcam, so `.mp4` files may not finalize on BlueStacks. Always test final `.mp4` playback, pinch-to-zoom, and segment rotation on a **physical Android phone**.
