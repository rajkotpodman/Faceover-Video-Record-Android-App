# Google Play Store Publishing Guide

Follow this checklist to prepare and publish **Continuous Video Recorder** on the Google Play Store.

---

## 1. Update Package & App Identity
Google Play does **not** allow `com.example.*` package IDs.
1. Open `app/build.gradle.kts` and change `applicationId`:
   ```kotlin
   applicationId = "com.yourcompany.continuousrecorder"
   ```
2. Update `versionCode` (integer, increment on every upload) and `versionName` (e.g., `"2.0.0"`).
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
Google Play requires a signed **Android App Bundle (`.aab`)**, not an unsigned or debug `.apk`.

1. In **Android Studio**, select **Build > Generate Signed Bundle / APK**.
2. Choose **Android App Bundle** and click **Next**.
3. Create a `.jks` keystore file and store it and its passwords safely—you cannot update your app on Play Store without it.
4. Build the **release** bundle (`./gradlew bundleRelease`), which outputs:
   `app/build/outputs/bundle/release/app-release.aab`

---

## 3. Google Play Policy & Permissions Checklist
Because this app records video in the background, pay close attention to Google Play policies:
- **Branding & Title:** Do **not** use words like *"spy"*, *"hidden"*, or *"secret"* in the Play Store title, description, or screenshots. Google Play strictly prohibits covert surveillance apps. Use clear framing such as **"Off-Lock-Screen Continuous Recorder"** or **"Dashcam Loop Recorder"**.
- **Visible Ongoing Notification:** Keep the persistent foreground notification visible whenever recording is active (already implemented in `RecordingService.kt`).
- **Foreground Service Declarations:** In **Play Console > App content > Foreground service permissions**, declare:
  - `FOREGROUND_SERVICE_CAMERA` (attach a short demo video showing recording start, ongoing notification, and Stop action).
  - `FOREGROUND_SERVICE_MEDIA_PROJECTION` (if keeping the **Device Sound** `AudioPlaybackCapture` option, or remove it if you only ship Mic/Off).
- **Android 14+ Background Mic Note:** If you want microphone audio captured while the screen is locked on Android 14+, also declare `FOREGROUND_SERVICE_MICROPHONE` and `foregroundServiceType="camera|microphone|mediaProjection"` in `AndroidManifest.xml` and Play Console.
- **Privacy Policy:** Host `PRIVACY_POLICY.md` at a public URL and enter it in **Play Console > App content > Privacy policy**.

---

## 4. Play Console Submission Steps
1. Register a **Google Play Developer** account ($25 one-time fee) and complete identity verification.
2. Create a new app and prepare store assets (512×512 icon, 1024×500 feature graphic, phone screenshots, descriptions).
3. Complete **App content** forms (Privacy Policy, No Ads, App Access, Content Rating, Data Safety, Foreground Service permissions).
4. *(New personal developer accounts)* Run a **Closed Testing** track (12+ testers opted in for 14 continuous days) before **Production** unlocks.
5. Upload `app-release.aab` and submit for review.
