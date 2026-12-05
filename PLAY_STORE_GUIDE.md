# Google Play Store Publishing Guide

Follow this checklist to prepare and publish **Continuous Video Recorder** on the Google Play Store.

---

## 1. Update Package & App Identity
Google Play does **not** allow `com.example.*` package IDs.
1. Open `app/build.gradle.kts` and change `applicationId`:
   ```kotlin
   applicationId = "com.yourcompany.continuousrecorder"
   ```
2. Update `versionCode` (integer, increment on every upload) and `versionName` (e.g., `"1.0.0"`).
3. Enable code shrinking for release builds in `app/build.gradle.kts`:
   ```kotlin
   release {
       isMinifyEnabled = true
       isShrinkResources = true
       proguardFiles(
           getDefaultProguardFile("proguard-android-optimize.txt"),
           "proguard-rules.pro"
       )
   }
   ```

---

## 2. Generate an Upload Keystore & Signed `.aab`
Google Play requires a signed **Android App Bundle (`.aab`)**, not a debug `.apk`.

1. In **Android Studio**, select **Build > Generate Signed Bundle / APK**.
2. Choose **Android App Bundle** and click **Next**.
3. Click **Create new...** to create a `.jks` keystore file (store it and its passwords safely—you cannot update your app on Play Store without it).
4. Select the **release** build variant and build.
5. Your signed bundle will be generated at:
   `app/build/outputs/bundle/release/app-release.aab`

*(Or via command line once `signingConfigs` is configured in `app/build.gradle.kts`: `./gradlew bundleRelease`)*

---

## 3. Google Play Policy & Permissions Checklist
Because this app records video in the background, pay close attention to Google Play policies:
- **Branding & Title:** Do **not** use words like *"spy"*, *"hidden"*, or *"secret"* in the Play Store title, description, or screenshots. Google Play strictly prohibits covert surveillance apps. Use clear, legitimate framing such as **"Continuous Loop Video Recorder"** or **"Dashcam Recorder"**.
- **Visible Ongoing Notification:** Keep the persistent foreground notification visible whenever recording is active (already implemented in `RecordingService.kt`).
- **Foreground Service Declaration:** In **Play Console > App content > Foreground service permissions**, declare `FOREGROUND_SERVICE_CAMERA` and attach a short screen-recording video showing how the user starts recording, sees the ongoing notification, and stops recording.
- **Android 14+ Audio Note:** If you need background audio recording on Android 14+, add `FOREGROUND_SERVICE_MICROPHONE` and `android:foregroundServiceType="camera|microphone"` in `AndroidManifest.xml` and declare both in Play Console.
- **Privacy Policy:** Publish `PRIVACY_POLICY.md` at a public URL (e.g., GitHub Pages or raw GitHub link) and enter that URL in **Play Console > App content > Privacy policy**.

---

## 4. Play Console Submission Steps
1. Register a **Google Play Developer** account ($25 one-time fee) and complete identity verification.
2. Create a new app in **Google Play Console**.
3. Prepare required store listing assets:
   - App icon (`512 × 512` PNG)
   - Feature graphic (`1024 × 500` PNG or JPG)
   - At least 2–4 phone screenshots
   - Short description & full description
4. Complete all **App content** forms:
   - Privacy Policy URL
   - Ads declaration (No ads)
   - App access (All functionality available without login)
   - Content rating questionnaire
   - Target audience & Data safety (no data collected or shared)
   - Foreground service permissions
5. *(For new personal developer accounts)* Run a **Closed Testing** track with at least 12 testers opted in for 14 continuous days before **Production** unlocks.
6. Upload `app-release.aab` and submit for review.
