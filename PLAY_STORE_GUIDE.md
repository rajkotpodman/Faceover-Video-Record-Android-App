# Google Play Store Publishing Guide

Follow these steps if you plan to publish **Faceover Video Record Android App** to Google Play.

---

## 1. Package Name & App Identity
1. Change `applicationId` in `app/build.gradle.kts` from `com.example.continuousrecorder` to your own unique reverse-domain package name (e.g., `com.yourname.faceoverrecorder`).
2. Update `namespace` and package declarations if you rename packages.
3. Replace the default launcher icons (`mipmap-*`) with your custom app icon.

---

## 2. Generate a Release Keystore & Sign the App Bundle (`.aab`)
Google Play requires `.aab` (Android App Bundle) signed with your own upload keystore:

1. Generate a keystore:
   ```bash
   keytool -genkey -v -keystore release-keystore.jks -keyalg RSA -keysize 2048 -validity 10000 -alias upload
   ```
2. Add `signingConfigs` in `app/build.gradle.kts` (store passwords in `local.properties` or environment variables—never commit `.jks` or secrets to Git).
3. Build the signed App Bundle:
   ```bash
   ./gradlew :app:bundleRelease
   ```
   Output: `app/build/outputs/bundle/release/app-release.aab`.

---

## 3. Foreground Service & Permissions Declarations (Play Console)
Google Play strictly reviews apps that use `CAMERA`, `RECORD_AUDIO`, and `FOREGROUND_SERVICE_CAMERA` / `FOREGROUND_SERVICE_MEDIA_PROJECTION`:

- **Foreground Service Declaration**: In Play Console -> **App content -> Foreground service permissions**, explain clearly that the user initiates continuous video recording and the persistent notification visibly indicates active camera recording when the screen locks.
- **Media Projection (if keeping `FOREGROUND_SERVICE_MEDIA_PROJECTION`)**: If you do not need internal Device Sound capture on Play Store, consider removing `FOREGROUND_SERVICE_MEDIA_PROJECTION` to simplify Play review; otherwise provide a short screen-recording demo video showing the user-initiated AudioPlaybackCapture prompt.
- **Privacy Policy URL**: Host `PRIVACY_POLICY.md` on a public URL (e.g., GitHub Pages) and link it in Play Console.
- **Data Safety Form**: Declare that no user data is collected or shared off-device.

---

## 4. Store Listing & Testing
1. Prepare at least 2–4 phone screenshots (16:9 or 9:16), a 512x512 high-res icon, and a 1024x500 feature graphic.
2. Upload `app-release.aab` to **Internal Testing** first, verify on a physical Android device, and then promote to **Production**.
