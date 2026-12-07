# AnkiSwipe

A Bunpo-inspired, swipe-based flashcard study companion for **AnkiDroid** built with Kotlin, Jetpack Compose, Material 3, DataStore Preferences, and Jetpack Glance.

## Requirements

- Android device (API 24+) with **AnkiDroid** installed
- AnkiDroid API enabled in **AnkiDroid → Settings → Advanced → Enable AnkiDroid API**
- Grant AnkiDroid database permission (`com.ichi2.anki.permission.READ_WRITE_DATABASE`) when prompted in AnkiSwipe

## Build Instructions

1. Ensure **JDK 17+** and the **Android SDK** (`ANDROID_SDK_ROOT`) are configured.
2. Build the Debug APK:
   ```bash
   ./gradlew assembleDebug
   ```
   *(Or `gradle assembleDebug` in environments using system Gradle.)*
3. Run local JVM & Robolectric unit tests:
   ```bash
   ./gradlew :app:testDebugUnitTest
   ```

## APK Output & Download

- Local Debug APK path:
  `app/build/outputs/apk/debug/app-debug.apk`
- GitHub Actions CI automatically runs `.github/workflows/build-apk.yml` on push/PR/manual dispatch and uploads the downloadable **`AnkiSwipe-debug-apk`** artifact from GitHub Actions → Workflow Run → **Artifacts**.
