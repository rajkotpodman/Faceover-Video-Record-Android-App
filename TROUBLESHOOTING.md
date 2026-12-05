# Troubleshooting Guide — Continuous Video Recorder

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
- **Cause:** Camera, Microphone, or Notification permission was denied.
- **Fix:**
  1. Tap the **Grant Permissions** button in the center of the screen.
  2. Choose **While using the app** (for Camera & Microphone) and **Allow** (for Notifications).
  3. If no popup appears when tapping the button:
     - Open phone **Settings > Apps > Continuous Video Recorder > Permissions**.
     - Set **Camera**, **Microphone**, and **Notifications** to **Allow**.
     - Reopen the app.

---

## 3. Recording Stops After Locking the Screen
- **Cause 1 (Most Common): Phone Battery Optimization**
  - Brands like Samsung, Xiaomi/Redmi, Oppo, Vivo, and Realme aggressively stop background apps when the screen is off.
  - **Fix:** Go to **Settings > Apps > Continuous Video Recorder > Battery** and set it to **Unrestricted** / **No restrictions**.
- **Cause 2: Swiping the App Out of Recent Apps**
  - **Fix:** Do **not** swipe the app away from the Recent Apps switcher. Just press the **Home** button or **Power** button to lock the screen.
- **Cause 3: Another App Opened the Camera**
  - **Fix:** Opening the stock Camera app, WhatsApp video call, Instagram camera, etc., takes control of the camera hardware and interrupts background recording.

---

## 4. No Audio (or Audio Stops) When Screen Is Locked on Android 14 / 15
- **Cause:** On Android 14 (API 34) and Android 15 (API 35), background microphone access requires `FOREGROUND_SERVICE_MICROPHONE` and `android:foregroundServiceType="camera|microphone"` in `AndroidManifest.xml`.
- **Current Build Status:** The current manifest uses `foregroundServiceType="camera"`. Video recording continues cleanly when locked, while Android 14+ may restrict background audio capture unless `microphone` is also declared as a foreground service type.

---

## 5. Recording Stops With "Low storage" Notification
- **Cause:** Your phone has less than **50 MB** of free internal storage.
- **Fix:**
  1. Move existing videos from `Movies/ContinuousRecorder/` to a computer or cloud storage, or delete old segments.
  2. Reopen the app or tap **Start Recording**.

---

## 6. I Can't See the Videos in My Gallery App
- **Fix:**
  1. Open your phone's **Files / My Files** app instead of Gallery.
  2. Navigate to **Internal storage > Movies > ContinuousRecorder**.
  3. If the video was just recorded, wait a few seconds or tap **Stop Recording** so Android finishes indexing the `.mp4` file.

---

## 7. Running on BlueStacks / Android Emulators
- On **BlueStacks 5 (Android 9 / Pie64)**, the app installs, auto-starts `RecordingService` in the foreground, and keeps running when backgrounded.
- However, BlueStacks' emulated camera (`INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY`) does not deliver hardware H.264 keyframes without a properly configured virtual webcam, so `.mp4` files may not finalize on BlueStacks. Always test final `.mp4` playback and 5-minute rotation on a **physical Android phone**.
