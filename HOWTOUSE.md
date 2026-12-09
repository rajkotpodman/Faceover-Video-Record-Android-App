# How to Use — Faceover Video Record Android App

Welcome! This guide explains every feature of the app in simple, step-by-step language so anyone can use it comfortably.

---

## 1. First Launch & Permissions

When you open the app for the first time, Android will ask for a few permissions:

1. **Camera** — Required to see and record video.
2. **Microphone (Record Audio)** — Required if you want sound in your recordings.
3. **Notifications** — Required on Android 13+ so the app can show a persistent recording status bar in your notification shade while recording in the background or with the screen locked.

Tap **Allow** for all permissions. As soon as permissions are granted, the camera preview appears and recording starts automatically.

---

## 2. Main Screen Overview

The main screen is designed to stay clean and uncluttered:

- **Top Status Bar**:
  - **REC badge & Timer**: Shows `REC` with a red dot and the current segment timer (e.g., `01:24 / 05:00`).
  - **Quality Pill**: Shows your active resolution, frame rate, and codec (e.g., `1080p · 30fps · H.265`).
  - **Faces / Ref Face Badge**: Appears when Face Detection or Photo Match is active.
  - **Files Button (Folder Icon)** & **Settings Button (Gear Icon)**: Top-right quick buttons.
- **Center Viewfinder**:
  - Shows your live camera feed.
  - **Pinch-to-Zoom**: Use two fingers to zoom in/out. Tap the zoom pill (e.g., `2.0x`) to reset back to `1.0x`.
  - **Auto-Hide HUD**: After ~4.5 seconds of not touching the screen, the buttons and bars fade away so you have a full, clean camera view. **Tap anywhere on the screen** to bring all controls back immediately.
- **Quick-Action AI & Filter Bar** (above the bottom dock):
  - **Face**: Turns real-time Face Detection ON/OFF.
  - **Body**: Turns real-time Body Pose skeleton detection ON/OFF.
  - **Filter**: Opens the horizontal color filter strip (`Normal`, `B&W`, `Warm Vintage`, `Vivid`, `Night Boost`, `Cool Tone`).
  - **Photo Match**: Turns Reference Photo Faceover ON/OFF.
- **Bottom Control Dock**:
  - **Stop / Start Recording** main button.
  - Quick toggles for **Camera Switch**, **Flash/Torch** (Back camera only), and **Audio** (`Mic` / `Device` / `Off`).

---

## 3. Recording While Screen Is Locked

1. Make sure **Keep Recording on Screen Lock** is enabled in **Settings** (it is ON by default).
2. Start recording (or let auto-start begin).
3. Press your phone's power button to lock/turn off the screen.
4. Recording continues in the background via the Foreground Service. You will see an ongoing notification in your notification panel showing recording status and elapsed time, with a **Stop** action if you want to stop without unlocking.

---

## 4. Automatic Video Splitting (Segments)

Instead of saving one giant file that could be lost if your battery dies, the app saves your video in safe segments:

- Default split interval: **5 minutes** (`VID_yyyyMMdd_HHmmss_part1.mp4`, `part2.mp4`, etc.).
- You can change this in **Settings** to `1 min`, `5 min`, `10 min`, `15 min`, `30 min`, or `Unlimited`.
- All videos are saved directly to your phone's `Movies/ContinuousRecorder/` folder.

---

## 5. Using Reference Photo Faceover (Face Match & Overlay)

This feature lets you pick a face photo from your gallery and overlay it smoothly over a matching face in the camera:

1. Open **Settings** (gear icon).
2. Scroll to the **Face Match & Faceover Overlay** section.
3. Tap **Pick Reference Photo** and select a clear, front-facing photo (like a passport or portrait photo).
4. Wait a moment for the status to say **Ref Face: Ready**.
5. Turn ON:
   - **Face Detection**
   - **Reference Face Match**
   - **Face Overlay on Video**
6. *(Optional)* If you want to test the overlay on any detected face regardless of similarity score, turn ON **Always Overlay on Any Detected Face (Test Match)**.
7. Adjust the **Similarity Threshold** slider if needed (default `0.50` works well in normal lighting).
8. Tap **Apply & Back** to return to the camera.

Now, when a matching face appears in front of the camera, the reference face blends smoothly over it with soft feathered edges (no square borders) and rotates naturally with head tilt—both on the live screen and in the saved `.mp4` video.

---

## 6. Viewing, Playing, Sharing, and Deleting Videos

1. Tap the **Files** icon in the top-right corner of the main screen.
2. You will see a summary of total videos and total storage used.
3. Each video card has three buttons:
   - **Play**: Opens the video in your device's video player.
   - **Share**: Opens the Android share sheet (WhatsApp, Drive, Email, etc.).
   - **Delete**: Asks for confirmation before permanently deleting the file.

---

## 7. Low-Storage Loud Alarm

If **Low-Storage Continuous Loud Alarm** is enabled in Settings, the app checks free space periodically while recording. If your phone's storage gets critically low, a loud alarm sounds and a **Stop Alarm** button appears so you don't unexpectedly run out of space.
