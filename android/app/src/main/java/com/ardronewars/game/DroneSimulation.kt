package com.ardronewars.game

import com.ardronewars.core.Quaternion
import com.ardronewars.core.Vec3
import com.ardronewars.game.DroneSimulationConstants.AUTO_RELOAD_DELAY_SEC
import com.ardronewars.game.DroneSimulationConstants.BOSS_CHARGE_MAX_SEC
import com.ardronewars.game.DroneSimulationConstants.BOSS_CHARGE_MIN_SEC
import com.ardronewars.game.DroneSimulationConstants.BOSS_SHOT_FLIGHT_SEC
import com.ardronewars.game.DroneSimulationConstants.BULLET_MAX_DMG
import com.ardronewars.game.DroneSimulationConstants.BULLET_MIN_DMG
import com.ardronewars.game.DroneSimulationConstants.ENEMY_FIRE_INTERVAL_SEC
import com.ardronewars.game.DroneSimulationConstants.ENEMY_SHOT_FLIGHT_SEC
import com.ardronewars.game.DroneSimulationConstants.ENEMY_TELEGRAPH_SEC
import com.ardronewars.game.DroneSimulationConstants.FIRE_INTERVAL_SEC
import com.ardronewars.game.DroneSimulationConstants.HIP_FIRE_SPREAD
import com.ardronewars.game.DroneSimulationConstants.HOVER_AMPLITUDE_M
import com.ardronewars.game.DroneSimulationConstants.HOVER_CYCLE_SEC
import com.ardronewars.game.DroneSimulationConstants.INITIAL_SPARE_AMMO
import com.ardronewars.game.DroneSimulationConstants.KILL_SPARE_BONUS
import com.ardronewars.game.DroneSimulationConstants.MAG_SIZE
import com.ardronewars.game.DroneSimulationConstants.MAX_PLAYER_HP
import com.ardronewars.game.DroneSimulationConstants.RELOAD_DURATION_SEC
import com.ardronewars.game.DroneSimulationConstants.SECTOR_COUNT
import com.ardronewars.game.DroneSimulationConstants.SECTOR_RAD
import com.ardronewars.game.DroneSimulationConstants.SWAY_AMPLITUDE_M
import com.ardronewars.game.DroneSimulationConstants.SWAY_CYCLE_SEC
import com.ardronewars.game.DroneSimulationConstants.TWO_PI
import com.ardronewars.game.DroneSimulationConstants.WAVE_SPARE_BONUS
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Callback implemented by the GPU-driven particle system so discrete simulation events
 * write spawn-once burst records with zero per-frame CPU particle iteration.
 */
interface GameParticleSink {
    fun emit(
        px: Float, py: Float, pz: Float,
        vx: Float, vy: Float, vz: Float,
        r: Float, g: Float, b: Float,
        size: Float, life: Float, gravity: Float,
    )

    fun emitStyled(
        px: Float, py: Float, pz: Float,
        vx: Float, vy: Float, vz: Float,
        r: Float, g: Float, b: Float,
        size: Float, life: Float, gravity: Float,
        dragRate: Float,
        mode: Float,
    ) = emit(px, py, pz, vx, vy, vz, r, g, b, size, life, gravity)

    fun burst(
        x: Float, y: Float, z: Float,
        r: Float, g: Float, b: Float,
        count: Int, size: Float, life: Float,
        spread: Float, gravity: Float,
    )

    fun burstStyled(
        x: Float, y: Float, z: Float,
        r: Float, g: Float, b: Float,
        count: Int, size: Float, life: Float,
        spread: Float, gravity: Float,
        dragRate: Float,
        mode: Float,
    ) = burst(x, y, z, r, g, b, count, size, life, spread, gravity)

    fun clear()
}

private data class SpawnSpec(
    val kind: DroneKind,
    val sector: Int,
    val angleRad: Float,
)

/**
 * Thread-safe world-locked drone simulation.
 * Features:
 * - 5 screen-friendly depth tiers (Long, Medium, Short, Close, Very Close) scaled to active FOV
 * - Sub-10 enemy damage (Normal 3-5, Hexa 7-8, Guard 8-10, Boss 7-10)
 * - Distance-based enemy hit accuracy (35% Long → 75% Very Close) with visible near-misses
 * - Boss 3-6 s random energy charge volley (GPU vortex + spatial hum + cancelable on kill)
 * - Zero per-frame CPU particle loops (all hover/rotor/ring/vortex/trail motion runs on GPU)
 */
class DroneSimulation(
    private val particleSink: GameParticleSink,
    private val audioSink: GameAudioSink,
) {
    private val rng = Random(System.nanoTime())

    val drones = ArrayList<DroneEntity>(28)
    val projectiles = ArrayList<EnemyProjectile>(16)

    private val spawnQueue = ArrayDeque<SpawnSpec>()
    private val activePopups = ArrayList<DamagePopup>(16)
    private val popupWorldPos = HashMap<Long, Vec3>(16)
    private val readyShooters = ArrayList<DroneEntity>(28)
    private val buzzGains = FloatArray(DroneKind.entries.size)
    private val buzzPans = FloatArray(DroneKind.entries.size)
    private val fwdTmp = FloatArray(3)
    private val rightTmp = FloatArray(3)
    private val upTmp = FloatArray(3)
    private val inCamTmp = FloatArray(3)
    private var lastViewSector = 0
    private var lastArrow: OffscreenArrow? = null
    private var hudDirty = true

    private var phase = GamePhase.PLAYING
    private var hp = MAX_PLAYER_HP
    private var mag = MAG_SIZE
    private var spare = INITIAL_SPARE_AMMO
    private var wave = 0
    private var score = 0
    private var kills = 0

    private var reloadingSec = 0f
    private var autoReloadDelaySec = -1f
    private var spawnTimerSec = 0f
    private var enemyBeatSec = ENEMY_FIRE_INTERVAL_SEC
    private var enemyTurnIndex = 0
    private var tierCounter = 0

    var clockSec = 0f
        private set
    private var lastShotClockSec = -10f
    private var hitMarkerSec = 0f
    private var hurtFlash = 0f
    private var evadedFlash = 0f
    private var evadedSide = 0f
    private var bannerMsg = ""
    private var bannerTimerSec = 0f
    private var currentZoomRatio = 1f
    private var currentScopeProgress = 0f
    private var currentRecoil = 0f
    private var activeBaseFovDeg = 55f

    private var nextDroneId = 1L
    private var nextPopupId = 1L
    private var lastHudPublishSec = -1f

    @Volatile private var fireHeld = false
    @Volatile private var pendingSingleShot = false
    @Volatile private var pendingReload = false
    @Volatile private var pendingRestart = true
    @Volatile private var scoped = false

    @Volatile var onShotVisual: (() -> Unit)? = null
    @Volatile var onResetVisual: (() -> Unit)? = null

    @Volatile var hudState: GameHudState = GameHudState()
        private set

    private val clipTmp = FloatArray(4)

    fun setFireHeld(held: Boolean) {
        if (held && !fireHeld) {
            pendingSingleShot = true
        }
        fireHeld = held
    }

    fun setScoped(isScoped: Boolean) {
        if (scoped != isScoped) {
            scoped = isScoped
            audioSink.onScopeChanged(isScoped)
        }
    }

    fun isScoped(): Boolean = scoped && phase == GamePhase.PLAYING

    fun isReloading(): Boolean = reloadingSec > 0f

    fun setPaused(paused: Boolean) {
        if (phase == GamePhase.GAME_OVER) return
        val next = if (paused) GamePhase.PAUSED else GamePhase.PLAYING
        if (phase != next) {
            phase = next
            if (paused) {
                fireHeld = false
                pendingSingleShot = false
                scoped = false
                audioSink.onScopeChanged(false)
                audioSink.onBossCharge(0f, 0f)
                buzzGains.fill(0f)
                buzzPans.fill(0f)
                audioSink.onSpatialBuzzArrays(buzzGains, buzzPans)
            }
            hudDirty = true
            publishHud(viewSector = lastViewSector, arrow = lastArrow)
        }
    }

    fun isPaused(): Boolean = phase == GamePhase.PAUSED

    fun requestReload() {
        pendingReload = true
    }

    fun requestRestart() {
        pendingRestart = true
    }

    fun updateScopeTelemetry(zoomRatio: Float, scopeProgress: Float, recoilAmount: Float, baseFovDeg: Float) {
        currentZoomRatio = zoomRatio
        currentScopeProgress = scopeProgress
        currentRecoil = recoilAmount
        if (abs(baseFovDeg - activeBaseFovDeg) > 0.5f) {
            activeBaseFovDeg = baseFovDeg
            for (i in drones.indices) {
                val d = drones[i]
                d.effectiveScale = DroneSimulationConstants.computeCloudScale(
                    tier = d.tier,
                    kind = d.kind,
                    distanceMeters = d.radiusMeters,
                    verticalFovDeg = activeBaseFovDeg,
                )
            }
        }
    }

    private fun resetGame() {
        drones.clear()
        projectiles.clear()
        spawnQueue.clear()
        activePopups.clear()
        popupWorldPos.clear()
        particleSink.clear()
        onResetVisual?.invoke()

        phase = GamePhase.PLAYING
        hp = MAX_PLAYER_HP
        mag = MAG_SIZE
        spare = INITIAL_SPARE_AMMO
        wave = 0
        score = 0
        kills = 0
        reloadingSec = 0f
        autoReloadDelaySec = -1f
        spawnTimerSec = 0f
        enemyBeatSec = ENEMY_FIRE_INTERVAL_SEC
        enemyTurnIndex = 0
        tierCounter = 0
        clockSec = 0f
        lastShotClockSec = -10f
        hitMarkerSec = 0f
        hurtFlash = 0f
        evadedFlash = 0f
        evadedSide = 0f
        scoped = false
        pendingSingleShot = false
        pendingReload = false
        fireHeld = false
        buzzGains.fill(0f)
        buzzPans.fill(0f)
        lastViewSector = 0
        lastArrow = null
        hudDirty = true
        audioSink.onBossCharge(0f, 0f)
        audioSink.onSpatialBuzzArrays(buzzGains, buzzPans)
        startNextWave()
        publishHud(viewSector = 0, arrow = null)
    }

    private fun startNextWave() {
        wave += 1
        if (wave > 1) {
            spare += WAVE_SPARE_BONUS
        }
        spawnQueue.clear()
        for (sec in 0 until SECTOR_COUNT) {
            val count = rng.nextInt(3, 5) // 3 or 4 drones per 60-degree sector
            for (i in 0 until count) {
                val idx = spawnQueue.size
                val frac = (i + randRange(0.20f, 0.80f)) / count
                val angle = (sec + frac) * SECTOR_RAD
                val kind = when {
                    wave % 3 == 0 && idx == 0 -> DroneKind.BOSS
                    idx % 5 == 3 -> DroneKind.HEXA
                    wave > 1 && rng.nextFloat() < min(wave * 0.08f, 0.50f) -> DroneKind.GUARD
                    else -> DroneKind.NORMAL
                }
                spawnQueue.addLast(SpawnSpec(kind = kind, sector = sec, angleRad = angle))
            }
        }
        spawnTimerSec = 0.6f
        showBanner("Wave $wave")
    }

    private fun spawnDrone(spec: SpawnSpec) {
        val tiers = DistanceTier.entries
        val tier = if (spec.kind == DroneKind.BOSS) {
            // Frame Boss impressively across Medium / Short / Close without clipping off-screen.
            val bossChoices = arrayOf(DistanceTier.MEDIUM, DistanceTier.SHORT, DistanceTier.CLOSE)
            bossChoices[rng.nextInt(bossChoices.size)]
        } else {
            tiers[tierCounter++ % tiers.size]
        }
        val baseRadius = tier.distanceMeters
        val kind = spec.kind

        var chosenHome = Vec3(0f, 0f, -baseRadius)
        var chosenRadius = baseRadius
        var effScale = DroneSimulationConstants.computeCloudScale(tier, kind, baseRadius, activeBaseFovDeg)
        val minSpacing = max(1.3f, effScale * 1.15f)

        for (attempt in 0 until 8) {
            val r = (baseRadius * randRange(0.95f, 1.05f) + if (attempt >= 4) (attempt - 3) * 0.65f else 0f)
                .coerceIn(3.4f, 15.2f)
            val jitterAngle = spec.angleRad + if (attempt > 0) randRange(-0.12f, 0.12f) else 0f
            val y = r * randRange(-0.04f, 0.14f)
            val candidate = Vec3(sin(jitterAngle) * r, y, -cos(jitterAngle) * r)
            val overlaps = drones.any { other ->
                val dx = other.home.x - candidate.x
                val dy = other.home.y - candidate.y
                val dz = other.home.z - candidate.z
                dx * dx + dy * dy + dz * dz < minSpacing * minSpacing
            }
            chosenHome = candidate
            chosenRadius = r
            if (!overlaps) break
        }

        effScale = DroneSimulationConstants.computeCloudScale(tier, kind, chosenRadius, activeBaseFovDeg)
        val hitChance = DroneSimulationConstants.accuracyForDistance(chosenRadius)
        val maxHp = if (kind.minHp == kind.maxHp) {
            kind.maxHp
        } else {
            rng.nextInt(kind.minHp, kind.maxHp + 1)
        }

        drones.add(
            DroneEntity(
                id = nextDroneId++,
                kind = kind,
                tier = tier,
                sector = spec.sector,
                angleRad = spec.angleRad,
                radiusMeters = chosenRadius,
                hitChance = hitChance,
                home = chosenHome,
                effectiveScale = effScale,
                maxHp = maxHp,
                hp = maxHp,
                pos = chosenHome,
            )
        )
    }

    fun step(
        dtSecRaw: Float,
        camToWorld: Quaternion,
        vpMatrix: FloatArray,
        trackingActive: Boolean,
    ) {
        val dt = dtSecRaw.coerceIn(0f, 0.05f)

        if (pendingRestart) {
            pendingRestart = false
            resetGame()
        }

        hitMarkerSec = max(0f, hitMarkerSec - dt)
        hurtFlash = max(0f, hurtFlash - dt * 1.6f)
        evadedFlash = max(0f, evadedFlash - dt * 1.8f)
        if (bannerTimerSec > 0f) {
            bannerTimerSec = max(0f, bannerTimerSec - dt)
            if (bannerTimerSec <= 0f) bannerMsg = ""
        }

        var pIdx = activePopups.size - 1
        while (pIdx >= 0) {
            val popup = activePopups[pIdx]
            val nextAge = popup.ageSec + dt
            if (nextAge >= popup.maxLifeSec) {
                activePopups.removeAt(pIdx)
                popupWorldPos.remove(popup.id)
            } else {
                val wp = popupWorldPos[popup.id]
                var sx = popup.screenNormX
                var sy = popup.screenNormY
                if (wp != null && projectToScreen(wp, vpMatrix, clipTmp)) {
                    sx = clipTmp[0]
                    sy = clipTmp[1]
                }
                activePopups[pIdx] = popup.copy(ageSec = nextAge, screenNormX = sx, screenNormY = sy)
            }
            pIdx--
        }

        if (phase != GamePhase.PLAYING || !trackingActive) {
            if (hudDirty || clockSec - lastHudPublishSec >= 0.08f) {
                publishHud(viewSector = lastViewSector, arrow = lastArrow)
            }
            if (phase == GamePhase.GAME_OVER) {
                clockSec += dt
            }
            return
        }

        clockSec += dt

        if (pendingReload) {
            pendingReload = false
            startReload()
        }
        if (autoReloadDelaySec >= 0f) {
            autoReloadDelaySec -= dt
            if (autoReloadDelaySec <= 0f) {
                autoReloadDelaySec = -1f
                startReload()
            }
        }
        if (reloadingSec > 0f) {
            reloadingSec -= dt
            if (reloadingSec <= 0f) {
                reloadingSec = 0f
                val load = min(MAG_SIZE - mag, spare)
                mag += load
                spare -= load
            }
        }

        val wantsShot = pendingSingleShot || fireHeld
        if (wantsShot) {
            pendingSingleShot = false
            tryFire(camToWorld)
        }

        if (spawnQueue.isNotEmpty()) {
            spawnTimerSec -= dt
            if (spawnTimerSec <= 0f) {
                spawnDrone(spawnQueue.removeFirst())
                spawnTimerSec = 0.08f
            }
        } else if (drones.isEmpty()) {
            startNextWave()
        }

        // Facing 60-degree sector (visible window = 3 sectors = 180°).
        camToWorld.rotateInto(0f, 0f, -1f, fwdTmp)
        val rawHeading = atan2(fwdTmp[0].toDouble(), -fwdTmp[2].toDouble()).toFloat()
        val normHeading = ((rawHeading % TWO_PI) + TWO_PI) % TWO_PI
        val viewSector = floor(normHeading / SECTOR_RAD).toInt() % SECTOR_COUNT
        lastViewSector = viewSector

        readyShooters.clear()
        var activeChargingBoss: DroneEntity? = null
        for (i in drones.indices) {
            val d = drones[i]
            d.visible = ((d.sector - viewSector + 7) % SECTOR_COUNT) < 3
            if (d.visible && d.ageSec > 0.70f) {
                readyShooters.add(d)
                if (d.kind == DroneKind.BOSS && d.isCharging) {
                    activeChargingBoss = d
                }
            } else if (!d.visible && d.kind == DroneKind.BOSS && d.isCharging) {
                // Hidden Boss resets charge fairly so it never shoots blindly from behind.
                d.isCharging = false
                d.chargeElapsedSec = 0f
                d.chargeProgress = 0f
            }
        }

        // Turn-based firing: if a Boss is mid-charge, hold regular beat until the Boss releases!
        val currentGunner = activeChargingBoss ?: if (readyShooters.isNotEmpty()) {
            readyShooters[enemyTurnIndex % readyShooters.size]
        } else {
            null
        }
        if (activeChargingBoss == null) {
            enemyBeatSec -= dt
        }

        val swayOmega = TWO_PI / SWAY_CYCLE_SEC
        val hoverOmega = TWO_PI / HOVER_CYCLE_SEC
        var bossHumLevel = 0f
        var bossHumPan = 0f

        for (i in drones.indices) {
            val d = drones[i]
            val sway = sin(clockSec * swayOmega + d.angleRad * 7f) * SWAY_AMPLITUDE_M
            val hover = sin(clockSec * hoverOmega + d.angleRad * 5f) * HOVER_AMPLITUDE_M
            val px = d.home.x + d.cosAngle * sway
            val py = d.home.y + hover
            val pz = d.home.z + d.sinAngle * sway
            d.px = px
            d.py = py
            d.pz = pz

            if (!d.seen && d.visible) {
                if (projectCoordsToScreen(px, py, pz, vpMatrix, clipTmp)) {
                    if (clipTmp[0] in 0f..1f && clipTmp[1] in 0f..1f) {
                        d.seen = true
                        particleSink.burstStyled(
                            px, py, pz,
                            d.kind.eyeR, d.kind.eyeG, d.kind.eyeB,
                            count = 32, size = 0.11f * d.effectiveScale.coerceAtMost(1.8f),
                            life = 0.78f, spread = 1.8f, gravity = 0f,
                            dragRate = 2.0f, mode = 0f,
                        )
                    }
                }
            }

            if (d.seen) {
                d.ageSec += dt
            }
            d.flinchSec = max(0f, d.flinchSec - dt)
            d.hitFlashSec = max(0f, d.hitFlashSec - dt)

            // Warp-in coalesce factor & elastic overshoot scale (animated inside GPU shader).
            d.warpInProgress = (d.ageSec * 1.45f).coerceIn(0f, 1f)
            val b = min(1f, d.ageSec * 1.5f) - 1f
            val warpScale = max(0.01f, 1f + 2.7f * b * b * b + 1.7f * b * b)
            d.renderScale = d.effectiveScale * warpScale

            if (d.kind == DroneKind.BOSS) {
                // Start a random 3-6 second Boss energy charge when the Boss holds the turn.
                if (!d.isCharging && d === currentGunner && enemyBeatSec <= ENEMY_TELEGRAPH_SEC) {
                    d.isCharging = true
                    d.chargeDurationSec = randRange(BOSS_CHARGE_MIN_SEC, BOSS_CHARGE_MAX_SEC)
                    d.chargeElapsedSec = 0f
                    d.chargeProgress = 0f
                }

                if (d.isCharging) {
                    d.chargeElapsedSec += dt
                    d.chargeProgress = (d.chargeElapsedSec / d.chargeDurationSec.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    d.eyeGlowIntensity = 1.6f + d.chargeProgress * 3.0f + sin(clockSec * (12f + 28f * d.chargeProgress)) * 0.6f
                    camToWorld.conjugateRotateInto(px, py, pz, inCamTmp)
                    bossHumLevel = d.chargeProgress
                    bossHumPan = (inCamTmp[0] / 5f).coerceIn(-1f, 1f)

                    if (d.chargeElapsedSec >= d.chargeDurationSec) {
                        d.isCharging = false
                        d.chargeElapsedSec = 0f
                        d.chargeProgress = 0f
                        enemyBeatSec = ENEMY_FIRE_INTERVAL_SEC
                        enemyTurnIndex += 1
                        launchEnemyProjectile(d, camToWorld, isBossShot = true)
                    }
                } else {
                    d.chargeProgress = 0f
                    d.eyeGlowIntensity = 1.1f
                }
            } else {
                val charging = d === currentGunner && enemyBeatSec < ENEMY_TELEGRAPH_SEC
                d.isCharging = charging
                d.chargeProgress = if (charging) {
                    (1f - (enemyBeatSec / ENEMY_TELEGRAPH_SEC)).coerceIn(0f, 1f)
                } else {
                    0f
                }
                d.eyeGlowIntensity = if (charging) {
                    2.0f + sin(clockSec * 30f) * 1.2f
                } else {
                    1.0f
                }
            }

            // Discrete low-frequency smoke puffs when damaged below 50% HP (GPU moves & fades them).
            if (d.visible && d.hp * 2 < d.maxHp) {
                d.smokeAccum += dt
                if (d.smokeAccum >= 0.16f) {
                    d.smokeAccum -= 0.16f
                    particleSink.emitStyled(
                        px + randRange(-0.14f, 0.14f) * d.effectiveScale,
                        py + randRange(0f, 0.12f) * d.effectiveScale,
                        pz + randRange(-0.14f, 0.14f) * d.effectiveScale,
                        randRange(-0.22f, 0.22f),
                        0.68f,
                        randRange(-0.22f, 0.22f),
                        0.28f, 0.29f, 0.32f,
                        size = 0.26f * d.effectiveScale.coerceAtMost(2.1f),
                        life = 1.05f,
                        gravity = -0.15f,
                        dragRate = 1.6f,
                        mode = 1f, // alpha-blended smoke pass
                    )
                }
            }
        }

        audioSink.onBossCharge(bossHumLevel, bossHumPan)

        // Regular drone firing every 2.0 seconds (Boss handles its own 3-6 s release above).
        if (enemyBeatSec <= 0f) {
            enemyBeatSec = ENEMY_FIRE_INTERVAL_SEC
            if (currentGunner != null && currentGunner.kind != DroneKind.BOSS) {
                enemyTurnIndex += 1
                launchEnemyProjectile(currentGunner, camToWorld, isBossShot = false)
            }
        }

        // Advance GPU-rendered projectile progress (zero per-frame trail particle emission!).
        var sIdx = projectiles.size - 1
        while (sIdx >= 0) {
            val s = projectiles[sIdx]
            s.progress += dt / s.flightDurationSec
            if (s.progress >= 0.94f) {
                projectiles.removeAt(sIdx)
                if (s.willHit) {
                    hp = max(0, hp - s.damage)
                    hurtFlash = 1f
                    hudDirty = true
                    audioSink.onHurt()
                    if (hp <= 0) {
                        phase = GamePhase.GAME_OVER
                        fireHeld = false
                        scoped = false
                        audioSink.onBossCharge(0f, 0f)
                        buzzGains.fill(0f)
                        buzzPans.fill(0f)
                        audioSink.onSpatialBuzzArrays(buzzGains, buzzPans)
                        audioSink.onGameOver()
                    }
                } else {
                    // Visible near-miss streaked harmlessly past the player!
                    evadedFlash = 1f
                    evadedSide = s.missSide
                    hudDirty = true
                    audioSink.onNearMiss()
                }
            }
            sIdx--
        }

        // Spatial stereo buzz from nearest visible drone per kind (zero allocations).
        if (phase == GamePhase.PLAYING) {
            buzzGains.fill(0f)
            buzzPans.fill(0f)
            for (i in drones.indices) {
                val d = drones[i]
                if (!d.visible) continue
                camToWorld.conjugateRotateInto(d.px, d.py, d.pz, inCamTmp)
                val dist = sqrt(inCamTmp[0] * inCamTmp[0] + inCamTmp[1] * inCamTmp[1] + inCamTmp[2] * inCamTmp[2])
                val gain = (0.85f / max(3f, dist)).coerceIn(0f, 1f)
                val idx = d.kind.ordinal
                if (gain > buzzGains[idx]) {
                    buzzGains[idx] = gain
                    buzzPans[idx] = (inCamTmp[0] / 5f).coerceIn(-1f, 1f)
                }
            }
            audioSink.onSpatialBuzzArrays(buzzGains, buzzPans)
        }

        val arrow = computeUnseenArrow(camToWorld, vpMatrix)
        lastArrow = arrow

        if (hudDirty || clockSec - lastHudPublishSec >= 0.05f) {
            publishHud(viewSector = viewSector, arrow = arrow)
        }
    }

    private fun launchEnemyProjectile(shooter: DroneEntity, camToWorld: Quaternion, isBossShot: Boolean) {
        val dmg = if (shooter.kind.minDmg == shooter.kind.maxDmg) {
            shooter.kind.maxDmg
        } else {
            rng.nextInt(shooter.kind.minDmg, shooter.kind.maxDmg + 1)
        }

        // Distance-based hit accuracy: 35% at Long (~14 m) up to 75% at Very Close (~3.6 m).
        val willHit = rng.nextFloat() < shooter.hitChance
        var endX = 0f
        var endY = -0.05f
        var endZ = 0f
        var missSide = 0f

        if (!willHit) {
            camToWorld.rotateInto(1f, 0f, 0f, rightTmp)
            camToWorld.rotateInto(0f, 1f, 0f, upTmp)
            val roll = rng.nextFloat()
            when {
                roll < 0.42f -> {
                    // Streak past left viewport edge.
                    val off = randRange(1.05f, 1.75f)
                    val upOff = randRange(-0.25f, 0.45f)
                    endX = -rightTmp[0] * off + upTmp[0] * upOff
                    endY = -rightTmp[1] * off + upTmp[1] * upOff
                    endZ = -rightTmp[2] * off + upTmp[2] * upOff
                    missSide = -1f
                }
                roll < 0.84f -> {
                    // Streak past right viewport edge.
                    val off = randRange(1.05f, 1.75f)
                    val upOff = randRange(-0.25f, 0.45f)
                    endX = rightTmp[0] * off + upTmp[0] * upOff
                    endY = rightTmp[1] * off + upTmp[1] * upOff
                    endZ = rightTmp[2] * off + upTmp[2] * upOff
                    missSide = 1f
                }
                else -> {
                    // Sail clearly overhead.
                    val upOff = randRange(0.95f, 1.35f)
                    val sideOff = randRange(-0.45f, 0.45f)
                    endX = rightTmp[0] * sideOff + upTmp[0] * upOff
                    endY = rightTmp[1] * sideOff + upTmp[1] * upOff
                    endZ = rightTmp[2] * sideOff + upTmp[2] * upOff
                    missSide = 0f
                }
            }
        }

        val midX = (shooter.px + endX) * 0.5f
        val midY = (shooter.py + endY) * 0.5f + if (willHit) randRange(0.10f, 0.25f) else randRange(0.20f, 0.55f)
        val midZ = (shooter.pz + endZ) * 0.5f

        projectiles.add(
            EnemyProjectile(
                startX = shooter.px,
                startY = shooter.py,
                startZ = shooter.pz,
                endX = endX,
                endY = endY,
                endZ = endZ,
                apexX = midX,
                apexY = midY,
                apexZ = midZ,
                launchClockSec = clockSec,
                flightDurationSec = if (isBossShot) BOSS_SHOT_FLIGHT_SEC else ENEMY_SHOT_FLIGHT_SEC,
                willHit = willHit,
                isBossShot = isBossShot,
                missSide = missSide,
                damage = dmg,
            )
        )
        audioSink.onEnemyFire()
    }

    private fun startReload() {
        if (phase != GamePhase.PLAYING || reloadingSec > 0f || mag >= MAG_SIZE || spare <= 0) {
            return
        }
        reloadingSec = RELOAD_DURATION_SEC
        audioSink.onReloadStart()
    }

    private fun tryFire(camToWorld: Quaternion) {
        if (phase != GamePhase.PLAYING || reloadingSec > 0f) return
        if (clockSec - lastShotClockSec < FIRE_INTERVAL_SEC) return

        if (mag <= 0) {
            lastShotClockSec = clockSec
            audioSink.onEmptyClick()
            if (spare > 0) {
                startReload()
            } else {
                showBanner("Out of ammunition")
            }
            return
        }

        lastShotClockSec = clockSec
        mag -= 1
        audioSink.onGunshot()
        onShotVisual?.invoke()
        if (mag == 0 && spare > 0) {
            autoReloadDelaySec = AUTO_RELOAD_DELAY_SEC
        }

        camToWorld.rotateInto(0f, 0f, -1f, fwdTmp)
        camToWorld.rotateInto(1f, 0f, 0f, rightTmp)
        camToWorld.rotateInto(0f, 1f, 0f, upTmp)
        val spread = if (scoped) 0f else HIP_FIRE_SPREAD
        val sx = randRange(-spread, spread)
        val sy = randRange(-spread, spread)
        val rawDirX = fwdTmp[0] + rightTmp[0] * sx + upTmp[0] * sy
        val rawDirY = fwdTmp[1] + rightTmp[1] * sx + upTmp[1] * sy
        val rawDirZ = fwdTmp[2] + rightTmp[2] * sx + upTmp[2] * sy
        val dirLen = sqrt(rawDirX * rawDirX + rawDirY * rawDirY + rawDirZ * rawDirZ).coerceAtLeast(1e-6f)
        val dirX = rawDirX / dirLen
        val dirY = rawDirY / dirLen
        val dirZ = rawDirZ / dirLen

        var bestDrone: DroneEntity? = null
        var bestProj = Float.MAX_VALUE
        for (i in drones.indices) {
            val d = drones[i]
            if (!d.visible) continue
            val proj = d.px * dirX + d.py * dirY + d.pz * dirZ
            if (proj <= 0f || proj >= bestProj) continue
            val cx = dirX * proj - d.px
            val cy = dirY * proj - d.py
            val cz = dirZ * proj - d.pz
            val hitRadius = max(0.38f, 0.50f * d.effectiveScale)
            if (cx * cx + cy * cy + cz * cz < hitRadius * hitRadius) {
                bestProj = proj
                bestDrone = d
            }
        }

        // Brief spawn-once bullet tracer streak (GPU fades automatically).
        val tracerLen = if (bestDrone != null) bestProj else 12f
        val fromX = rightTmp[0] * 0.14f - upTmp[0] * 0.10f + fwdTmp[0] * 0.35f
        val fromY = rightTmp[1] * 0.14f - upTmp[1] * 0.10f + fwdTmp[1] * 0.35f
        val fromZ = rightTmp[2] * 0.14f - upTmp[2] * 0.10f + fwdTmp[2] * 0.35f
        val toX = dirX * tracerLen
        val toY = dirY * tracerLen
        val toZ = dirZ * tracerLen
        for (step in 2..12) {
            val t = step / 12f
            particleSink.emitStyled(
                fromX + (toX - fromX) * t,
                fromY + (toY - fromY) * t,
                fromZ + (toZ - fromZ) * t,
                0f, 0f, 0f,
                1.0f, 0.84f, 0.50f,
                size = 0.036f, life = 0.06f + step * 0.008f, gravity = 0f,
                dragRate = 0.1f, mode = 0f,
            )
        }

        hudDirty = true
        if (bestDrone != null) {
            val dmg = rng.nextInt(BULLET_MIN_DMG, BULLET_MAX_DMG + 1)
            bestDrone.hp -= dmg
            bestDrone.flinchSec = 0.15f
            bestDrone.flinchDirX = dirX
            bestDrone.flinchDirY = dirY
            bestDrone.flinchDirZ = dirZ
            bestDrone.hitFlashSec = 0.10f
            hitMarkerSec = 0.15f
            audioSink.onHit()

            val pId = nextPopupId++
            popupWorldPos[pId] = Vec3(bestDrone.px, bestDrone.py, bestDrone.pz)
            activePopups.add(
                DamagePopup(
                    id = pId,
                    damage = dmg,
                    screenNormX = 0.5f,
                    screenNormY = 0.5f,
                    ageSec = 0f,
                )
            )

            particleSink.burstStyled(
                bestDrone.px, bestDrone.py, bestDrone.pz,
                1.0f, 0.78f, 0.38f,
                count = 18, size = 0.08f, life = 0.45f, spread = 2.4f, gravity = 3.2f,
                dragRate = 1.4f, mode = 0f,
            )

            if (bestDrone.hp <= 0) {
                emitExplosion(bestDrone)
                if (bestDrone.kind == DroneKind.BOSS) {
                    audioSink.onBossCharge(0f, 0f)
                }
                drones.remove(bestDrone)
                score += bestDrone.kind.score
                kills += 1
                spare += KILL_SPARE_BONUS
                audioSink.onExplosion()
            }
        }
    }

    private fun emitExplosion(d: DroneEntity) {
        val cx = d.px; val cy = d.py; val cz = d.pz
        val exScale = d.effectiveScale.coerceIn(0.8f, 2.4f)
        // Core fireball (additive)
        particleSink.burstStyled(cx, cy, cz, 1.0f, 0.48f, 0.10f, 70, 0.34f * exScale, 0.65f, 2.2f * exScale, 0f, 1.8f, 0f)
        // Bright flying sparks (additive)
        particleSink.burstStyled(cx, cy, cz, 1.0f, 0.94f, 0.72f, 55, 0.08f * exScale, 1.25f, 5.4f, 3.2f, 0.9f, 0f)
        // Energy core shrapnel in drone color (additive)
        particleSink.burstStyled(cx, cy, cz, d.kind.eyeR, d.kind.eyeG, d.kind.eyeB, 42, 0.10f * exScale, 1.15f, 4.2f, 2.2f, 1.1f, 0f)
        // Dark matte cloud fragments & lingering smoke (alpha pass)
        particleSink.burstStyled(cx, cy, cz, 0.16f, 0.17f, 0.20f, 38, 0.36f * exScale, 1.70f, 1.1f * exScale, -0.25f, 1.6f, 1f)
        // Expanding horizontal shockwave ring (additive)
        for (i in 0 until 40) {
            val a = i * (TWO_PI / 40f)
            particleSink.emitStyled(
                cx, cy, cz,
                cos(a) * 5.2f * exScale, 0f, sin(a) * 5.2f * exScale,
                d.kind.eyeR * 0.6f + 0.4f, d.kind.eyeG * 0.6f + 0.25f, d.kind.eyeB * 0.6f + 0.1f,
                size = 0.11f * exScale, life = 0.46f, gravity = 0f,
                dragRate = 1.4f, mode = 0f,
            )
        }
    }

    private fun computeUnseenArrow(camToWorld: Quaternion, vpMatrix: FloatArray): OffscreenArrow? {
        var unseenCount = 0
        var target: DroneEntity? = null
        for (i in drones.indices) {
            val d = drones[i]
            if (!d.seen) {
                unseenCount += 1
                if (target == null) target = d
            }
        }
        val arrowDrone = target ?: return null

        camToWorld.conjugateRotateInto(arrowDrone.px, arrowDrone.py, arrowDrone.pz, inCamTmp)
        val projected = projectCoordsToScreen(arrowDrone.px, arrowDrone.py, arrowDrone.pz, vpMatrix, clipTmp)
        val onScreen = projected && inCamTmp[2] < 0f && clipTmp[0] in 0.04f..0.96f && clipTmp[1] in 0.04f..0.96f
        if (onScreen) return null

        val dir = if (abs(inCamTmp[0]) > abs(inCamTmp[1]) || inCamTmp[2] >= 0f) {
            if (inCamTmp[0] < 0f) ArrowDirection.LEFT else ArrowDirection.RIGHT
        } else {
            if (inCamTmp[1] < 0f) ArrowDirection.DOWN else ArrowDirection.UP
        }

        val nx = when (dir) {
            ArrowDirection.LEFT -> 0.16f
            ArrowDirection.RIGHT -> 0.84f
            ArrowDirection.UP, ArrowDirection.DOWN -> 0.50f
        }
        val ny = when (dir) {
            ArrowDirection.UP -> 0.18f
            ArrowDirection.DOWN -> 0.82f
            ArrowDirection.LEFT, ArrowDirection.RIGHT -> 0.50f
        }
        return OffscreenArrow(
            direction = dir,
            normX = nx,
            normY = ny,
            unseenCount = unseenCount,
        )
    }

    private fun projectToScreen(worldPos: Vec3, vpMatrix: FloatArray, out: FloatArray): Boolean =
        projectCoordsToScreen(worldPos.x, worldPos.y, worldPos.z, vpMatrix, out)

    private fun projectCoordsToScreen(x: Float, y: Float, z: Float, vpMatrix: FloatArray, out: FloatArray): Boolean {
        val cx = vpMatrix[0] * x + vpMatrix[4] * y + vpMatrix[8] * z + vpMatrix[12]
        val cy = vpMatrix[1] * x + vpMatrix[5] * y + vpMatrix[9] * z + vpMatrix[13]
        val cz = vpMatrix[2] * x + vpMatrix[6] * y + vpMatrix[10] * z + vpMatrix[14]
        val cw = vpMatrix[3] * x + vpMatrix[7] * y + vpMatrix[11] * z + vpMatrix[15]
        if (cw <= 0.001f) return false
        val ndcX = cx / cw
        val ndcY = cy / cw
        val ndcZ = cz / cw
        out[0] = (ndcX + 1f) * 0.5f
        out[1] = (1f - ndcY) * 0.5f
        out[2] = ndcZ
        out[3] = cw
        return ndcZ in -1f..1f
    }

    private fun showBanner(message: String) {
        bannerMsg = message
        bannerTimerSec = 2.4f
        hudDirty = true
    }

    private fun publishHud(viewSector: Int, arrow: OffscreenArrow?) {
        lastHudPublishSec = clockSec
        hudDirty = false
        var visibleCount = 0
        for (i in drones.indices) {
            if (drones[i].visible) visibleCount++
        }
        val popupsCopy = if (activePopups.isEmpty()) {
            emptyList()
        } else {
            ArrayList(activePopups)
        }
        hudState = GameHudState(
            phase = phase,
            hp = hp,
            maxHp = MAX_PLAYER_HP,
            mag = mag,
            maxMag = MAG_SIZE,
            spare = spare,
            reloading = reloadingSec > 0f,
            reloadProgress = if (reloadingSec > 0f) {
                (1f - reloadingSec / RELOAD_DURATION_SEC).coerceIn(0f, 1f)
            } else {
                0f
            },
            wave = wave,
            score = score,
            kills = kills,
            aliveCount = drones.size + spawnQueue.size,
            visibleCount = visibleCount,
            viewSector = viewSector,
            hitMarkerActive = hitMarkerSec > 0f,
            hurtFlashAlpha = hurtFlash,
            evadedFlashAlpha = evadedFlash,
            evadedSide = evadedSide,
            scoped = isScoped(),
            scopeProgress = currentScopeProgress,
            zoomRatio = currentZoomRatio,
            recoilAmount = currentRecoil,
            bannerMessage = bannerMsg,
            arrow = arrow,
            damagePopups = popupsCopy,
        )
    }

    private fun randRange(minVal: Float, maxVal: Float): Float =
        minVal + rng.nextFloat() * (maxVal - minVal)
}
