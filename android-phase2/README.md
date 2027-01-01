# AR Drone Wars — Phase 2 (Native Android)

This is the standalone **Phase 2** native Android project for **AR Drone Wars**, adding world-locked drones, sectors, wave spawning, enemy fire, particle explosions, and ray-hit shooting on top of Phase 1.

## What is included in Phase 2
- **All of Phase 1**: Kotlin + Jetpack Compose, single module (`:app`), single activity (`MainActivity.kt`), CameraX full-screen back camera preview, exact Camera2/CameraX FOV matching, `Sensor.TYPE_GAME_ROTATION_VECTOR` quaternion aiming with display rotation remap, strict gyroscope check, camera permission/Retry/App Settings UI, offline (`minSdk 24`), zero XML layouts, zero Java, zero WebView/NDK.
- **Sectors & spawning**: Six 60° sectors around 360° with 3–4 drones per sector each wave across 3 non-overlapping depth tiers (`4.5 m`, `8 m`, `13 m`). Only the facing sector plus one on each side (`180°`) render; hidden drones keep their world position and HP and never respawn.
- **Idle motion & arrows**: Slow side-to-side sway (`0.25 m`, `10 s` cycle), gentle vertical hover (`0.10 m`, `7 s` cycle), and directional arrows pointing toward drones you have not seen yet.
- **Drone types**:
  - **Normal**: HP `20–30`, damage `10–15`, score `100`, 4 rotors.
  - **Guard**: HP `30–45`, damage `20–25`, score `200`, 4 rotors + dual chin rails.
  - **Hexa**: HP `25–35`, damage `12–18`, score `150`, 6 rotors + dual chin rails.
  - **Boss**: HP `50`, damage `35`, score `500`, larger hull with top cone + equatorial ring + 2 rotating outer rings (every 3rd wave).
- **Drone visuals (OpenGL ES 3.0)**: Spinning rotors, blinking red/green nav lights, billboarded world-space HP bars, warp-in animation, hit flinch + flash, smoke below half HP, and pooled GPU particle explosions (1,200 slots).
- **Enemy fire**: Every `2 s`, one visible drone takes its turn to fire. Its eye glows and pulls charge sparks for `0.7 s` before launching a glowing projectile with trail (~`1.7 s` flight).
- **Shooting & HUD**: Player HP `500` (no regen, Game Over + Restart at `0`), magazine `25`, spare `200` (`+50` per wave, `+5` per kill), reload `0.8 s` (auto-reload when empty), `10–15` damage per bullet, ray hit test, crosshair hit marker, projected floating damage numbers, red damage vignette, tap = single shot / hold = automatic (`0.32 s` interval).

## Deferred to later phases
- **Phase 3**: 3D right hand + PBR Desert Eagle with red dot sight, recoil, slide blowback, shell casings, muzzle flash, 2.5× synchronized scope zoom, vibration, and synthesized audio (`AudioTrack`/`SoundPool`).
- **Phase 4**: Desert home screen with animated preview, Pause screen, and saved Settings.
- **Phase 5**: Performance & 60 fps optimization.

## How to build & test Phase 2
1. Open the extracted folder in **Android Studio** (Koala / Ladybug or newer with JDK 17).
2. Let Gradle sync download AndroidX Compose and CameraX dependencies (the compiled APK runs 100% offline).
3. Run on a real Android 7.0+ phone with a hardware gyroscope and OpenGL ES 3.0.

## Phase 2 test checklist on your phone
1. **360° sector visibility**: Press **Recenter**, turn slowly around 360°, and confirm unseen-drone arrows guide you to remaining sectors while visible drones stay anchored in world space and hidden drones retain HP.
2. **Warp-in & types**: Verify Normal, Guard, Hexa (6 rotors), and Boss (Wave 3, rotating rings) look distinct with spinning rotors, blinking lights, and world-space HP bars.
3. **Enemy telegraph & shots**: Wait in front of visible drones—confirm only one fires every ~2 s, its eye glows/charges ~0.7 s beforehand, and the projectile takes ~1.7 s to reach you.
4. **Tap vs hold FIRE**: Confirm tapping fires one shot, holding fires automatically (~0.32 s interval), ray hits pop yellow damage numbers + red hit marker, smoke starts below half HP, and kills explode into particles and grant `+5` spare ammo.
5. **Reload & wave bonus**: Empty the 25-round mag to confirm auto-reload (`0.8 s`), clear Wave 1 to confirm `+50` spare ammo on Wave 2, and confirm HP `0` triggers **Drone Swarm Won** + working **Restart**.
