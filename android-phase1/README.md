# AR Drone Wars — Phase 1 (Native Android)

This is the standalone **Phase 1** native Android project for **AR Drone Wars**.

## What is included in Phase 1
- **Single module (`:app`), single activity (`MainActivity.kt`)**, 100% Kotlin + Jetpack Compose.
- **No XML layouts**, **no Java**, **no WebView/HTML/JS**, **no NDK/C++**, **no INTERNET permission** (100% offline).
- **CameraX full-screen back camera preview** (`PreviewView`, `FILL_CENTER`, `ImplementationMode.PERFORMANCE`).
- **OpenGL ES 3.0 transparent overlay** (`GLSurfaceView` inside `AndroidView`, `setZOrderMediaOverlay(true)`) rendering one world-locked `0.85 m` cube fixed at `(0, 0, -4.5 m)`.
- **Quaternion sensor aiming** via `Sensor.TYPE_GAME_ROTATION_VECTOR`, remapped for display rotation (`ROTATION_0 / 90 / 180 / 270`) and converted from Android's Z-up world frame into OpenGL's Y-up frame (`-Z` forward).
- **Strict gyroscope check**: if the phone has no hardware gyroscope (or lacks `TYPE_GAME_ROTATION_VECTOR`), the app shows a clear error banner and does **not** fake tracking.
- **Exact camera FOV matching**: reads active camera ID from `Camera2CameraInfo`, focal length (with live `CaptureResult.LENS_FOCAL_LENGTH` updates), `SENSOR_INFO_PHYSICAL_SIZE`, active array crop, sensor orientation, stream buffer aspect crop, and `PreviewView` `FILL_CENTER` viewport crop.
- **Camera permission flow**: asks at launch; if denied, displays clear instructions and **Retry** (plus **Open App Settings** if permanently denied).
- **Landscape, immersive fullscreen, keep screen on, `minSdk = 24`**.

## How to build & test Phase 1
1. Open the extracted folder in **Android Studio** (Koala / Ladybug or newer with JDK 17).
2. Wait for Gradle sync to download AndroidX Compose and CameraX dependencies (first sync only; the built app itself runs fully offline).
3. Connect an Android phone (Android 7.0 / API 24+ with a hardware gyroscope and OpenGL ES 3.0).
4. Click **Run** (`MainActivity`).
