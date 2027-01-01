# AR Drone Wars — Phases 4 & 5 Final (Native Android)

This is the complete standalone **AR Drone Wars** native Android project including **Phase 1** (camera, sensors, world-locked cube), **Phase 2** (drones, sectors, shooting), **Phase 3** (3D right hand + PBR Desert Eagle, red dot sight, 2.5× synchronized scope, FX, procedural audio, haptics), **Phase 4** (animated desert Home screen, Pause menu, Game Over screen, saved Settings), and **Phase 5** (60 fps zero-allocation render and audio optimizations).

## What is included in Phases 4 & 5
- **Animated Desert Home Screen (`HomeScreen.kt` + `HomePreviewRenderer.kt`)**:
  - Full-screen pure Kotlin OpenGL ES 3.0 sunlit desert sky dome, procedural undulating dunes with horizon haze, hovering animated 3D drone (spinning rotors, blinking nav lights, pulsing eye), and floating PBR Desert Eagle preview.
  - **Play**, **Settings**, and **Sound on / Sound off** controls. Camera permission is requested only when entering gameplay.
- **Pause & Game Over Menus (`GameScreen.kt`)**:
  - **HUD**: ammo left, Pause button, wave/score/kills/sector readout, HP right, scaled Reload, Recenter, Sound toggle, scaled Scope, and scaled Fire buttons.
  - **Pause**: freezes simulation, particles, weapon animations, and drone buzz; offers **Resume**, **Restart**, **Settings**, and **Home**.
  - **Game Over**: wave/score/kills summary with **Restart** and **Home**.
  - Hardware Back button pauses/resumes during gameplay and closes Settings cleanly.
- **Saved Settings (`GameSettings.kt` + `SettingsOverlay.kt`)**:
  - Stored offline via `SharedPreferences` and accessible from both Home and Pause:
    - **Sound** on/off
    - **Volume** (`0% – 100%`)
    - **Fire button size** (`0.7× – 1.6×`)
    - **Scope button size** (`0.7× – 1.6×`)
    - **Reload button size** (`0.7× – 1.6×`)
    - **Field-of-view trim** (`-15° – +15°`, applied live to virtual FOV)
    - **Reset defaults** button.
- **Phase 5 Performance Optimizations (60 fps target)**:
  - **Zero-allocation hot simulation loop (`DroneSimulation.kt` + `Quaternion.kt`)**: scalar `px/py/pz` coordinates, cached `cos/sin` per drone, pre-allocated `readyShooters` list and vector scratch arrays, `rotateInto` / `conjugateRotateInto` quaternion helpers, and dirty-checked 20 Hz HUD snapshot throttling to minimize Jetpack Compose recompositions.
  - **Audio IPC deadband (`SoundEngine.kt`)**: zero-allocation `updateSpatialBuzzArrays` plus `0.015` stereo gain change threshold to skip redundant `AudioTrack.setStereoVolume()` Binder calls.
  - **Renderer & Particle optimizations (`DroneWorldRenderer.kt`, `WeaponRenderer.kt`, `ParticleSystem.kt`)**: `aliveHint` early-out when no particles are active, cached FOV trigonometry (`tan`/`atan`/`pointScale`), texture unit binding cache (`boundTex`) to avoid redundant `glBindTexture`, float `RAD_TO_DEG` multipliers, and skipped cull-state toggles when zero drones are visible.

## Hard rules maintained
- **Kotlin + Jetpack Compose**, single activity (`MainActivity.kt`), single module (`:app`).
- **OpenGL ES 3.0** in Kotlin (`GLSurfaceView` over CameraX `PreviewView`).
- **Zero** WebView, HTML, JavaScript, web-to-APK, Java, XML layouts, NDK/C++, or `INTERNET` permission (`minSdk 24`, 100% offline).

## How to build & test
1. Open the extracted folder in **Android Studio** (Koala / Ladybug or newer with JDK 17).
2. Let Gradle sync download AndroidX Compose and CameraX dependencies (the compiled APK runs 100% offline).
3. Run on a real Android 7.0+ phone with a hardware gyroscope and OpenGL ES 3.0.

## Final test checklist on your phone
1. **Animated desert Home screen**: Verify the sky dome, dunes, hovering 3D drone, and floating Desert Eagle render smoothly before camera permission is requested; test **Sound on/off** and **Settings**.
2. **Saved Settings persistence**: Adjust volume, Fire/Scope/Reload sizes (`0.7×–1.6×`), and FOV trim (`-15° to +15°`). Force-close and reopen the app to confirm settings persist.
3. **Pause & Back button**: During gameplay, tap **Pause** or press Back; verify drones, particles, projectiles, and drone buzz freeze. Test **Resume**, **Restart**, **Settings** (from Pause), and **Home**.
4. **Game Over flow**: Reach 0 HP and verify **Drone Swarm Won** offers working **Restart** and **Home** buttons.
5. **60 fps stability**: Play through Waves 1–3 (including Boss and multi-layer explosions) and verify smooth frame pacing, zero audio stutter, and responsive multi-touch scoped firing.
