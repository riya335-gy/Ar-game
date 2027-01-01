# AR Drone Wars — Phase 3 (Native Android)

This is the standalone **Phase 3** native Android project for **AR Drone Wars**, adding the 3D right hand and PBR Desert Eagle with red dot sight, recoil/slide blowback/muzzle flash/shell casings, synchronized 2.5× scope zoom with machined metal ring, vibration feedback, and 100% procedural offline audio (`AudioTrack`) on top of Phases 1 and 2.

## What is included in Phase 3
- **All of Phases 1 & 2**: Kotlin + Jetpack Compose, single module (`:app`), single activity (`MainActivity.kt`), CameraX full-screen back camera preview, exact Camera2/CameraX FOV matching, `Sensor.TYPE_GAME_ROTATION_VECTOR` quaternion aiming with display rotation remap, strict gyroscope check, camera permission/Retry/App Settings UI, 6 sectors (3–4 drones each), 3 depth tiers (`4.5 m`, `8 m`, `13 m`), Normal/Guard/Hexa/Boss drones, warp-in/smoke/particle explosions, turn-based 2 s enemy fire with 0.7 s telegraph, ray-hit shooting, hit marker, floating damage numbers, offline (`minSdk 24`), zero XML layouts, zero Java, zero WebView/NDK, zero `INTERNET` permission.
- **3D Right Hand & PBR Desert Eagle (`WeaponRenderer.kt` + `ProceduralTextures.kt`)**:
  - Extruded slide, lower frame, knurled grip, 5 slide serrations, dark recessed barrel bore, trigger guard, trigger, red dot mount, outer shroud, translucent cyan lens, glowing red dot, wrapped right hand + fingers + thumb + forearm + olive tactical sleeve.
  - Procedural 128×128 grime/noise, brushed steel roughness, height-derived metal normal map, diamond knurled grip normal map, skin/cloth noise, 64×64 desert sky reflection strip (IBL), and radial muzzle flash starburst texture.
  - GGX-inspired PBR shader with tangent-less `dFdx`/`dFdy` normal perturbation and live orange muzzle flash point light.
  - Recoil kicks only the gun (never the world), blows back the slide, flashes the muzzle light/sprite, and ejects tumbling brass shell casings. Reloading drops and tilts the gun.
- **Synchronized 2.5× Scope (`CameraPreviewLayer.kt` + `DroneWorldRenderer.kt` + `GameScreen.kt`)**:
  - CameraX `PreviewView` scales via `graphicsLayer` in lockstep with the exact OpenGL `tan/tan` FOV ratio so real background objects and 3D drones zoom together with zero lens-switch lag.
  - Machined concentric metal scope ring with radial knurling ticks, subtle cyan glass interior, precision crosshair lines, glowing red dot, and recoil shake. Camera imagery stays fully visible outside the ring (no black sides).
  - Multi-touch **SCOPE** button: tap (`< 250 ms`) toggles scope on/off, hold (`>= 250 ms`) scopes only while held. Fires cleanly with **FIRE** while scoped (zero spread when scoped).
- **Procedural Audio & Haptics (`SoundEngine.kt` + `Haptics.kt`)**:
  - Synthesized entirely in code using `AudioTrack` (`22050 Hz` PCM 16-bit): gunshot (3-voice pool), 3-stage reload (mag out `0 ms`, mag in `350 ms`, rack `600 ms`), empty click, scope in/out, hit chime, drone fire, explosion (2-voice pool), game over, seamless ambient desert wind loop, and 4 looping stereo spatial drone buzz tracks (`Normal` `180 Hz`, `Guard` `240 Hz`, `Hexa` `130 Hz`, `Boss` `90 Hz`).
  - Compact **Sound on / Sound off** toggle in the bottom-left HUD bar.
  - API 24–35 safe vibration on gunshots (`35 ms`) and player damage (`90 ms`).

## Deferred to later phases
- **Phase 4**: Animated desert home screen with drone and gun preview, Pause menu, and saved Settings (volume, sound, button scale `0.7–1.6`, FOV trim).
- **Phase 5**: Performance & 60 fps optimization.

## How to build & test Phase 3
1. Open the extracted folder in **Android Studio** (Koala / Ladybug or newer with JDK 17).
2. Let Gradle sync download AndroidX Compose and CameraX dependencies (the compiled APK runs 100% offline).
3. Run on a real Android 7.0+ phone with a hardware gyroscope and OpenGL ES 3.0.

## Phase 3 test checklist on your phone
1. **Desert Eagle PBR & animations**: Confirm the right hand and Desert Eagle render cleanly in front of drones with metallic reflections, slide blowback, muzzle flash light/sprite, tumbling brass shell casings, reload drop/tilt, and zero world shake on recoil.
2. **Synchronized 2.5× scope**: Confirm real camera objects and 3D drones zoom together smoothly with zero drift, the outer camera stays visible outside the machined metal ring (no black sides), and tapping **SCOPE** (`< 250 ms`) toggles while holding (`>= 250 ms`) is momentary.
3. **Multi-touch fire while scoped**: Hold **SCOPE** with one thumb and tap/hold **FIRE** with the other to confirm simultaneous scoped shooting with recoil shake and zero spread.
4. **Synthesized audio & spatial buzz**: Wear headphones or listen on speaker to verify gunshot, 3-stage reload, scope in/out, hit chime, drone fire, explosion, ambient wind, game over, and left/right stereo buzz tracking nearest visible drones per type.
5. **Vibration & Sound toggle**: Verify short vibration pulses on shooting and stronger pulses on taking damage, and confirm **Sound off** silences all tracks and loops cleanly.
