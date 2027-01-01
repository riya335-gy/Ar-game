# AR Drone Wars — Final Native Android Build

This is the complete standalone **AR Drone Wars** native Android project (Kotlin + Jetpack Compose + OpenGL ES 3.0 + CameraX + `Sensor.TYPE_GAME_ROTATION_VECTOR` quaternion aiming, single activity `MainActivity.kt`, single module `:app`, `minSdk 24`, 100% offline).

## Major Upgrade Highlights
- **100% GPU-Driven Pure Particle-Cloud Drones (`DroneCloudRenderer.kt`)**:
  - Zero solid hull, arm, rotor, or ring meshes in gameplay or on the Home screen preview.
  - Each drone archetype (**Normal**, **Hexa**, **Guard**, **Boss**) is baked **once** into an immutable `GL_STATIC_DRAW` VBO. Rotor spin, hover shimmer, blinking nav beacons, thruster wisps, Boss triple-ring counter-rotation, Boss inward energy vortex, warp-in coalesce, and hit-flinch ripples execute **entirely in OpenGL ES 3.0 vertex shaders** with zero per-frame CPU particle updates.
  - Dual-pass rendering pairs an **alpha-blended matte dark shell** (readable over bright sky/walls) with an **additive emissive glow pass**.
  - Incoming enemy shots and curved glowing plasma wakes are also evaluated purely on the GPU from a single static trail VBO.
- **100% GPU-Driven Spawn-Once FX Ring Buffer (`ParticleSystem.kt`)**:
  - 2,400-slot ring buffer using closed-form exponential drag and gravity kinematics directly in the vertex shader (`age = uTime - aParams.x`).
  - Only newly spawned event slices are written via `glBufferSubData`; expired particles clip automatically on the GPU with zero CPU loops, zero sorting, and zero allocations.
- **5 Screen-Friendly Distance Tiers (`DroneTypes.kt` + `DroneSimulation.kt`)**:
  - **Long (~14 m)**: ~18–22% screen height · **35%** hit chance
  - **Medium (~10 m)**: ~28–33% screen height · **45%** hit chance
  - **Short (~7 m)**: ~38–44% screen height · **55%** hit chance
  - **Close (~5 m)**: ~48–54% screen height · **65%** hit chance
  - **Very Close (~3.6 m)**: ~58–64% screen height · **75%** hit chance
  - Scales dynamically with live camera vertical FOV so proportions stay consistent across different phone resolutions.
- **Rebalanced Sub-10 Damage & Visible Near-Misses**:
  - **Normal** (1): `3–5` damage · **Hexa** (2): `7–8` damage · **Guard** (3): `8–10` damage · **Boss**: `7–10` max damage.
  - Missed shots curve past the left, right, or upper edge of the viewport with a subtle `EVADED` cue and procedural near-miss whoosh—zero phantom damage or hurt flash.
- **Boss 3–6 Second Energy Charge Volley**:
  - Each Boss volley rolls a random **3.0–6.0 s** charge phase: ambient shell particles pull inward toward the eye core, the three orbital halos accelerate, an escalating stereo charge hum plays (`SoundEngine.kt`), and a charge progress bar fills beneath the Boss HP bar. Destroying the Boss mid-charge cancels the volley.
- **Smooth 0.55 s Cinematic Sniper Scope (`DroneWorldRenderer.kt`, `WeaponRenderer.kt`, `GameScreen.kt`)**:
  - Single cubic-eased `0.0 ↔ 1.0` progress timer (`0.55 s` each way, reversible smoothly mid-transition) driving synchronized OpenGL FOV + CameraX `zoomRatio`, metal scope ring fade/settle (`1.18× → 1.0×`, transparent outside the ring), smooth Desert Eagle tuck/fade, and crosshair ↔ red-dot crossfade. Multi-touch firing remains responsive throughout the zoom.

## Also Included
- Animated desert Home screen (`HomeScreen.kt` + `HomePreviewRenderer.kt`) with **Play**, **Settings**, and **Sound on/off**.
- Pause menu (**Resume**, **Restart**, **Settings**, **Home**), Game Over menu (**Restart**, **Home**), and Hardware Back handling.
- Offline saved Settings (`SharedPreferences`): sound, volume, Fire/Scope/Reload button sizes (`0.7×–1.6×`), FOV trim (`-15°–+15°`).
- Procedural offline `AudioTrack` audio (gunshot, 3-stage reload, empty click, scope in/out, hit, spatial drone buzz, Boss energy charge hum, near-miss whoosh, drone fire, explosion, wind, game over).

## Hard Rules Verified
- Kotlin + Jetpack Compose, single activity, single module, `minSdk 24`, offline.
- Zero WebView, HTML, JavaScript, web-to-APK, Java, XML layouts, NDK/C++, or `INTERNET` permission.

## Build & Test
1. Open the extracted folder in **Android Studio** (Koala / Ladybug or newer with JDK 17).
2. Let Gradle sync download AndroidX Compose and CameraX dependencies (the compiled APK runs 100% offline).
3. Run on a real Android 7.0+ phone with a hardware gyroscope and OpenGL ES 3.0.
