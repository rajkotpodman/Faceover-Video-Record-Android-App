# How to Use Continuous Video Recorder — Complete Beginner's Guide

Welcome! This guide is written for **everyone**—you do **not** need any technical or programming knowledge to install and use this app on your Android phone.

Follow each step slowly from top to bottom.

---

## Table of Contents
1. [What Does This App Do?](#1-what-does-this-app-do)
2. [Before You Start (What You Need)](#2-before-you-start-what-you-need)
3. [Step 1: Download the App (APK File) to Your Phone](#3-step-1-download-the-app-apk-file-to-your-phone)
4. [Step 2: Install the App on Your Android Phone](#4-step-2-install-the-app-on-your-android-phone)
5. [Step 3: Open the App & Allow Permissions](#5-step-3-open-the-app--allow-permissions)
6. [Step 4: Understand the Screen (What You Will See)](#6-step-4-understand-the-screen-what-you-will-see)
7. [Step 5: Recording With the Screen Locked or Turned Off](#7-step-5-recording-with-the-screen-locked-or-turned-off)
8. [Step 6: How 5-Minute Video Splitting Works](#8-step-6-how-5-minute-video-splitting-works)
9. [Step 7: How to Stop and Restart Recording](#9-step-7-how-to-stop-and-restart-recording)
10. [Step 8: Where to Find and Watch Your Saved Videos](#10-step-8-where-to-find-and-watch-your-saved-videos)
11. [Step 9: Important Battery Settings (So Your Phone Doesn't Stop Recording)](#11-step-9-important-battery-settings-so-your-phone-doesnt-stop-recording)
12. [Step 10: Storage Space & Safety](#12-step-10-storage-space--safety)
13. [Frequently Asked Questions (FAQ)](#13-frequently-asked-questions-faq)

---

## 1. What Does This App Do?

**Continuous Video Recorder** turns your Android phone into a hands-free, continuous video recorder:
- **Starts automatically:** As soon as you open the app, it starts recording right away—you do not even have to press a record button.
- **Keeps recording when the screen is off:** You can press the power button to lock your phone screen or switch to another app, and recording continues safely in the background.
- **Saves videos every 5 minutes:** Instead of creating one giant video file that could get corrupted if your battery dies, the app automatically saves a finished video every **5 minutes** and immediately starts the next 5-minute video.
- **Shows a clear status notification:** While recording, you will always see a small notification in your phone's top status bar so you know it is running and can stop it anytime with one tap.

---

## 2. Before You Start (What You Need)

- An **Android phone or tablet** running **Android 8.0 or newer** (almost all phones made in the last 7–8 years qualify).
- At least **1–2 GB of free storage space** (5 minutes of HD/Full-HD video takes roughly 300–600 MB depending on your phone).
- A charged battery (or a power bank/charger if you plan to record for several hours).

---

## 3. Step 1: Download the App (APK File) to Your Phone

Because this app is shared directly on GitHub (not on the Google Play Store yet), you install it using an `.apk` file:

1. On your Android phone, open your web browser (such as **Chrome**).
2. Go to the Releases page of this project:
   - `https://github.com/rajkotpodman/spy-camera/releases`
3. Under the latest release (for example, **v1.0.0 - Initial Release**), look for **Assets**.
4. Tap **`spy-camera-v1.0.0-debug.apk`** to download it.
5. Wait until your browser finishes downloading the file (you will see a "Download complete" notification).

---

## 4. Step 2: Install the App on Your Android Phone

Android protects your phone by asking permission before installing apps downloaded from a web browser. This is normal.

1. Tap the **"Download complete"** notification (or open your phone's **Files / My Files** app and go to the **Downloads** folder, then tap `spy-camera-v1.0.0-debug.apk`).
2. If you see a popup saying **"For your security, your phone currently isn't allowed to install unknown apps from this source"**:
   - Tap **Settings** on that popup.
   - Turn ON **Allow from this source**.
   - Press the **Back** button once.
3. Tap **Install**.
4. Wait a few seconds until you see **"App installed"**.
5. Tap **Open** (or find **Continuous Video Recorder** on your home screen / app drawer).

> **Note about Google Play Protect:** If Play Protect asks whether you want to scan or install an unrecognized app, tap **More details > Install anyway** (this happens for any app not downloaded from the Play Store).

---

## 5. Step 3: Open the App & Allow Permissions

The very first time you open **Continuous Video Recorder**, Android will ask you for permissions. The app **cannot** record without these permissions.

Please tap **Allow** / **While using the app** for each popup:

1. **Camera permission** (*"Allow Continuous Video Recorder to take pictures and record video?"*)
   - Tap **While using the app**.
2. **Microphone / Audio permission** (*"Allow Continuous Video Recorder to record audio?"*)
   - Tap **While using the app**.
3. **Notifications permission** *(On Android 13, 14, and 15)* (*"Allow Continuous Video Recorder to send you notifications?"*)
   - Tap **Allow**.
   - *Why this is needed:* Android requires apps that record in the background to display an ongoing status notification.
4. **Storage permission** *(Only on older Android 8 or Android 9 phones)*
   - Tap **Allow** so the app can save videos to your `Movies` folder.

### What if I accidentally tapped "Don't allow"?
- You will see a message on screen saying permissions are required and a **"Grant Permissions"** button in the middle.
- Tap **Grant Permissions** and select **Allow** / **While using the app**.
- If the popup no longer appears (because you denied it twice), open your phone's **Settings > Apps > Continuous Video Recorder > Permissions**, enable **Camera**, **Microphone**, and **Notifications**, then reopen the app.

---

## 6. Step 4: Understand the Screen (What You Will See)

As soon as all permissions are granted, the app starts automatically:

1. **Camera Preview (Full Screen):** You will see what your back camera is currently looking at.
2. **Top Status Bar (Dark Overlay):**
   - **Line 1 — Recording Status:**
     - `Initializing camera…` (for 1–2 seconds while starting up)
     - `● Recording Active (Segment #1)` (recording has started!)
   - **Line 2 — Segment Timer:**
     - `Segment Timer: 00:00 / 05:00`
     - Counts up every second (`00:01`, `00:02`, … up to `05:00`).
3. **Bottom Button:**
   - A red **"Stop Recording"** button. You do **not** need to touch anything to start—only use this button when you want to stop.

---

## 7. Step 5: Recording With the Screen Locked or Turned Off

You do **not** have to leave your phone screen lit up:

1. Confirm the top text says **`● Recording Active (Segment #1)`**.
2. You can now:
   - Press your phone's **Power button** to turn the screen off / lock the phone, **OR**
   - Press the **Home button** to use other apps.
3. **How to check if it is still recording while locked:**
   - Tap the screen or press the Power button once to light up the lock screen (you don't even need to unlock it), or swipe down from the top of the screen.
   - You will see a persistent notification:
     - **Title:** `Recording Active • Segment #1`
     - **Text:** `Elapsed: 01:42 / 05:00` (continuously updating!)
4. When you unlock your phone and reopen **Continuous Video Recorder**, the camera preview reappears and the timer stays in sync with the ongoing recording.

> **Important Note for Android 14 & Android 15 Users:** If you lock the screen on Android 14/15, your phone may restrict microphone audio in the background unless `camera|microphone` foreground service type is enabled, while video continues. See [TROUBLESHOOTING.md](TROUBLESHOOTING.md) for details.

---

## 8. Step 6: How 5-Minute Video Splitting Works

To keep your recordings safe and easy to manage:

1. Every video segment records for **5 minutes (`05:00`)**.
2. When the timer reaches `05:00`:
   - The app cleanly finishes and saves **Segment #1** to your phone's storage.
   - Within a fraction of a second, it automatically begins **Segment #2**.
   - The screen and notification update to `Segment #2` and the timer resets to `00:00 / 05:00`.
3. This repeats continuously (`Segment #1`, `Segment #2`, `Segment #3`, …) until **you stop it** or your phone runs low on storage.

### Why is 5-minute splitting better?
- If your phone battery runs out after 43 minutes, you still keep **8 complete 5-minute videos** safely saved on your phone instead of losing one huge 43-minute file.
- Shorter 5-minute files are also much easier to play, share, or copy to a computer.

---

## 9. Step 7: How to Stop and Restart Recording

You have **two easy ways** to stop recording:

### Method A: From Inside the App
1. Open **Continuous Video Recorder**.
2. Tap the red **"Stop Recording"** button at the bottom of the screen.
3. The current video finishes saving immediately, the notification disappears, and the status changes to **`Recording Stopped`**.

### Method B: Directly From the Notification (Fastest!)
1. Swipe down from the top of your phone screen to open notifications.
2. Find the **Continuous Video Recorder** notification.
3. Tap **"Stop Recording"** directly on the notification.
4. Recording stops and saves the current video right away—even without opening the app.

### How to Start Recording Again
- If you stopped recording and want to start again:
  - Tap the **"Start Recording"** button on the screen, **OR**
  - Close and reopen the app.

---

## 10. Step 8: Where to Find and Watch Your Saved Videos

All recorded videos are saved in your phone's standard **Movies** folder:

```text
Internal Storage / Movies / ContinuousRecorder /
```

### How to open them easily:
1. **Using Your Gallery / Google Photos App:**
   - Open **Photos** or **Gallery**.
   - Go to **Library / Albums**.
   - Look for an album named **`ContinuousRecorder`** (or **Movies**).
   - Tap any video to play it!
2. **Using Your Files / My Files App:**
   - Open **Files** (or **My Files** on Samsung).
   - Tap **Internal storage > Movies > ContinuousRecorder**.
   - You will see files named like:
     - `VID_20261205_104500_part1.mp4`
     - `VID_20261205_105000_part2.mp4`
     - `VID_20261205_105500_part3.mp4`
   - The numbers in the filename tell you the exact **Date (`YYYYMMDD`)**, **Time (`HHMMSS`)**, and **Part number (`part1`, `part2`, …)**.

---

## 11. Step 9: Important Battery Settings (So Your Phone Doesn't Stop Recording)

Some Android phone brands try to save battery by shutting down apps when the screen is off for a long time. If you want uninterrupted multi-hour recording, do this **one-time setting**:

1. Open your phone's **Settings**.
2. Go to **Apps > Continuous Video Recorder > Battery** (or **App battery usage**).
3. Select **Unrestricted** (or **Don't optimize** / **No restrictions**).

### Brand-Specific Tips:
- **Samsung:** Settings > Apps > Continuous Video Recorder > Battery > **Unrestricted**.
- **Xiaomi / Redmi / POCO (MIUI / HyperOS):** Settings > Apps > Manage apps > Continuous Video Recorder > Battery saver > **No restrictions**. Also lock the app in the Recent Apps screen if needed.
- **Oppo / Realme / OnePlus:** Settings > Apps > App management > Continuous Video Recorder > Battery usage > enable **Allow background activity**.

---

## 12. Step 10: Storage Space & Safety

- Before starting every new 5-minute segment, the app checks how much free space is left on your phone.
- If free space drops below **50 MB**, the app **stops recording safely** and shows a notification (`Low storage. Recording stopped safely.`) so your phone does not freeze or corrupt your saved videos.
- Remember to occasionally move old videos to a computer or delete ones you no longer need!

---

## 13. Frequently Asked Questions (FAQ)

**Q: Do I need internet / Wi-Fi / mobile data for this app to work?**
- **No.** Everything is recorded and saved directly on your phone. No internet connection is needed.

**Q: Are my videos uploaded anywhere?**
- **No.** Your videos stay 100% private on your phone inside `Movies/ContinuousRecorder/`.

**Q: Can I use other apps while recording?**
- **Yes**, as long as the other app does not try to use the camera at the same time (for example, opening the built-in Camera app or taking a video call will conflict with the camera).

**Q: What happens if I close the app from the Recent Apps screen?**
- Swiping the app away from Recent Apps may stop the background service on some phones. Instead, simply press the **Home** button or press the **Power** button to lock your screen.

**Q: How long is each saved video?**
- Up to **5 minutes**. The last video before you tap **Stop Recording** will simply be however many seconds/minutes had elapsed since that segment started (for example, 1 minute 20 seconds).
