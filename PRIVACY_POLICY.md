# Privacy Policy — Off-Lock-Screen Continuous Video Recorder

**Effective Date:** December 5, 2026

**Continuous Video Recorder** is an offline-first Android application. Your privacy is completely respected—this app does **not** collect, transmit, sell, or share any personal data.

---

## 1. Data & Permissions We Use
To perform its core recording features, the app requests only the permissions you grant on your device:
- **Camera (`CAMERA`):** Used solely to record video locally on your device.
- **Microphone (`RECORD_AUDIO`):** Used solely when **Mic Sound** is selected to record audio locally alongside video.
- **Device Audio (`MediaProjection` / `AudioPlaybackCapture`):** Requested interactively only if you select **Device Sound** in Settings; captures internal playback locally without uploading anything.
- **Notifications (`POST_NOTIFICATIONS`):** Used solely to display a visible, ongoing status notification while recording is active and an alert if storage runs critically low.
- **Storage / Media (`READ_MEDIA_VIDEO`, `WRITE_EXTERNAL_STORAGE` on Android 9 and below):** Used solely to save and manage your `.mp4` segments in `Movies/ContinuousRecorder/`.

## 2. How Your Videos Are Stored
- All recordings are stored **100% locally on your device** in `Internal Storage/Movies/ContinuousRecorder/`.
- The app has **no `INTERNET` permission** and **no backend servers**. Nothing is ever uploaded to the cloud or any third party.
- You have full control over your recordings and can play, share, or permanently delete them anytime from the in-app **Recorded Files** screen or your device's Files app.

## 3. Analytics & Third-Party SDKs
- This app does **not** include advertising SDKs, analytics trackers, or crash-reporting services.

## 4. Transparency & User Control
- While recording is active, a persistent notification is always displayed in your Android notification shade showing the active segment, elapsed time, and a **Stop Recording** button.

## 5. Contact
If you have any questions about this Privacy Policy, please open an issue on the GitHub repository:
- https://github.com/rajkotpodman/off-lock-screen-video-recording/issues
