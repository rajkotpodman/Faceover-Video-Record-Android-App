# Privacy Policy

**Effective Date:** December 2026

**Faceover Video Record Android App** ("the App") is committed to protecting your privacy. All video recording, audio capture, face detection, pose detection, and faceover overlay processing occur **100% locally on your device**.

## 1. Data We Do Not Collect
- The App does **not** collect, transmit, upload, or share any personal data, video recordings, audio recordings, facial landmarks, embeddings, or reference photos to any external server or third party.
- The App contains **no analytics SDKs, no advertising SDKs, and no cloud telemetry**.

## 2. Permissions & How They Are Used
- **Camera (`CAMERA`)**: Used solely to display the live camera preview and record `.mp4` video files locally to your device storage.
- **Microphone (`RECORD_AUDIO`)**: Used solely when you select Mic Sound or Device Sound audio recording.
- **Foreground Service & Notifications (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CAMERA`, `POST_NOTIFICATIONS`)**: Used to keep continuous recording active when the screen is locked and to show a persistent status notification with a Stop control.
- **Storage / Media (`READ_MEDIA_VIDEO`, `WRITE_EXTERNAL_STORAGE` on Android 9 and below)**: Used to save recorded `.mp4` files to `Movies/ContinuousRecorder/` and display them in the in-app Recorded Files viewer.

## 3. Local Reference Photos & Biometric-Style Features
- When you pick a reference photo for Face Match / Faceover Overlay, the cropped image and mathematical feature vector are stored strictly in the app's private local directory (`filesDir/reference_face/`).
- You can clear or delete the saved reference face at any time from Settings.

## 4. User Control
- You have full control over all recorded videos via the in-app **Recorded Files** screen or your device's file manager (`Movies/ContinuousRecorder/`).

## 5. Contact
For questions or issues, please open an issue on the project's GitHub repository.
