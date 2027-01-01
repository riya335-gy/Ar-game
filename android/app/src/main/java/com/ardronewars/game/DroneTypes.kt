package com.ardronewars.game

import com.ardronewars.core.Vec3
import kotlin.math.tan

/**
 * Five screen-friendly depth tiers mirroring the requested small-to-very-close progression
 * while scaling proportionally to screen height and live camera FOV on every Android device.
 */
enum class DistanceTier(
    val label: String,
    val distanceMeters: Float,
    val targetScreenHeightFrac: Float,
    val hitChance: Float,
) {
    LONG(
        label = "Long",
        distanceMeters = 14.0f,
        targetScreenHeightFrac = 0.20f, // 18%–22% screen height (small)
        hitChance = 0.35f,
    ),
    MEDIUM(
        label = "Medium",
        distanceMeters = 10.0f,
        targetScreenHeightFrac = 0.305f, // 28%–33% screen height (medium)
        hitChance = 0.45f,
    ),
    SHORT(
        label = "Short",
        distanceMeters = 7.0f,
        targetScreenHeightFrac = 0.41f, // 38%–44% screen height (big)
        hitChance = 0.55f,
    ),
    CLOSE(
        label = "Close",
        distanceMeters = 5.0f,
        targetScreenHeightFrac = 0.51f, // 48%–54% screen height (medium-big)
        hitChance = 0.65f,
    ),
    VERY_CLOSE(
        label = "Very Close",
        distanceMeters = 3.6f,
        targetScreenHeightFrac = 0.61f, // 58%–64% screen height (largest)
        hitChance = 0.75f,
    ),
}

enum class DroneKind(
    val displayName: String,
    val minHp: Int,
    val maxHp: Int,
    val minDmg: Int,
    val maxDmg: Int,
    val score: Int,
    val cloudSizeMultiplier: Float,
    val rotorCount: Int,
    val hasChinRails: Boolean,
    val hasBossRings: Boolean,
    val bodyR: Float,
    val bodyG: Float,
    val bodyB: Float,
    val eyeR: Float,
    val eyeG: Float,
    val eyeB: Float,
) {
    // Drone 1: Normal — 3 to 5 damage
    NORMAL(
        displayName = "Normal",
        minHp = 20,
        maxHp = 30,
        minDmg = 3,
        maxDmg = 5,
        score = 100,
        cloudSizeMultiplier = 1.00f,
        rotorCount = 4,
        hasChinRails = false,
        hasBossRings = false,
        bodyR = 0.14f,
        bodyG = 0.17f,
        bodyB = 0.21f,
        eyeR = 0.22f,
        eyeG = 0.78f,
        eyeB = 1.00f,
    ),
    // Drone 2: Hexa (6 rotors) — 7 to 8 damage
    HEXA(
        displayName = "Hexa",
        minHp = 25,
        maxHp = 35,
        minDmg = 7,
        maxDmg = 8,
        score = 150,
        cloudSizeMultiplier = 1.08f,
        rotorCount = 6,
        hasChinRails = true,
        hasBossRings = false,
        bodyR = 0.11f,
        bodyG = 0.18f,
        bodyB = 0.22f,
        eyeR = 0.16f,
        eyeG = 0.94f,
        eyeB = 0.86f,
    ),
    // Drone 3: Guard — 8 to 10 damage
    GUARD(
        displayName = "Guard",
        minHp = 30,
        maxHp = 45,
        minDmg = 8,
        maxDmg = 10,
        score = 200,
        cloudSizeMultiplier = 1.12f,
        rotorCount = 4,
        hasChinRails = true,
        hasBossRings = false,
        bodyR = 0.18f,
        bodyG = 0.20f,
        bodyB = 0.16f,
        eyeR = 1.00f,
        eyeG = 0.26f,
        eyeB = 0.18f,
    ),
    // Boss: 3-6 s random energy charge, max damage 7 to 10
    BOSS(
        displayName = "Boss",
        minHp = 50,
        maxHp = 50,
        minDmg = 7,
        maxDmg = 10,
        score = 500,
        cloudSizeMultiplier = 1.24f,
        rotorCount = 4,
        hasChinRails = true,
        hasBossRings = true,
        bodyR = 0.15f,
        bodyG = 0.11f,
        bodyB = 0.20f,
        eyeR = 0.98f,
        eyeG = 0.56f,
        eyeB = 0.16f,
    ),
}

enum class GamePhase {
    PLAYING,
    PAUSED,
    GAME_OVER,
}

enum class ArrowDirection {
    LEFT,
    RIGHT,
    UP,
    DOWN,
}

data class OffscreenArrow(
    val direction: ArrowDirection,
    val normX: Float,
    val normY: Float,
    val unseenCount: Int,
)

data class DamagePopup(
    val id: Long,
    val damage: Int,
    val screenNormX: Float,
    val screenNormY: Float,
    val ageSec: Float,
    val maxLifeSec: Float = 0.80f,
)

data class DroneEntity(
    val id: Long,
    val kind: DroneKind,
    val tier: DistanceTier,
    val sector: Int,
    val angleRad: Float,
    val radiusMeters: Float,
    val hitChance: Float,
    val home: Vec3,
    var effectiveScale: Float,
    val maxHp: Int,
    var hp: Int,
    var pos: Vec3,
    var px: Float = pos.x,
    var py: Float = pos.y,
    var pz: Float = pos.z,
    val cosAngle: Float = kotlin.math.cos(angleRad),
    val sinAngle: Float = kotlin.math.sin(angleRad),
    val seed: Float = (id % 997L).toFloat() * 0.137f,
    var visible: Boolean = false,
    var seen: Boolean = false,
    var ageSec: Float = 0f,
    var warpInProgress: Float = 0f,
    var renderScale: Float = 0.01f,
    var flinchSec: Float = 0f,
    var flinchDirX: Float = 0f,
    var flinchDirY: Float = 0f,
    var flinchDirZ: Float = 0f,
    var hitFlashSec: Float = 0f,
    var isCharging: Boolean = false,
    var chargeDurationSec: Float = 0f,
    var chargeElapsedSec: Float = 0f,
    var chargeProgress: Float = 0f,
    var eyeGlowIntensity: Float = 1f,
    var smokeAccum: Float = 0f,
)

/**
 * Immutable-trajectory enemy shot evaluated purely on the GPU vertex shader
 * (head orb + trailing wake follow the parametric curve from launchClockSec).
 */
data class EnemyProjectile(
    val startX: Float,
    val startY: Float,
    val startZ: Float,
    val endX: Float,
    val endY: Float,
    val endZ: Float,
    val apexX: Float,
    val apexY: Float,
    val apexZ: Float,
    val launchClockSec: Float,
    val flightDurationSec: Float,
    val willHit: Boolean,
    val isBossShot: Boolean,
    val missSide: Float, // -1 left, +1 right, 0 overhead
    val damage: Int,
    var progress: Float = 0f,
)

data class GameHudState(
    val phase: GamePhase = GamePhase.PLAYING,
    val hp: Int = DroneSimulationConstants.MAX_PLAYER_HP,
    val maxHp: Int = DroneSimulationConstants.MAX_PLAYER_HP,
    val mag: Int = DroneSimulationConstants.MAG_SIZE,
    val maxMag: Int = DroneSimulationConstants.MAG_SIZE,
    val spare: Int = DroneSimulationConstants.INITIAL_SPARE_AMMO,
    val reloading: Boolean = false,
    val reloadProgress: Float = 0f,
    val wave: Int = 0,
    val score: Int = 0,
    val kills: Int = 0,
    val aliveCount: Int = 0,
    val visibleCount: Int = 0,
    val viewSector: Int = 0,
    val hitMarkerActive: Boolean = false,
    val hurtFlashAlpha: Float = 0f,
    val evadedFlashAlpha: Float = 0f,
    val evadedSide: Float = 0f,
    val scoped: Boolean = false,
    val scopeProgress: Float = 0f,
    val zoomRatio: Float = 1f,
    val recoilAmount: Float = 0f,
    val bannerMessage: String = "",
    val arrow: OffscreenArrow? = null,
    val damagePopups: List<DamagePopup> = emptyList(),
)

/** Audio & haptic callbacks emitted by the simulation without coupling game logic to Android APIs. */
interface GameAudioSink {
    fun onGunshot() {}
    fun onEmptyClick() {}
    fun onReloadStart() {}
    fun onScopeChanged(scoped: Boolean) {}
    fun onHit() {}
    fun onEnemyFire() {}
    fun onNearMiss() {}
    fun onExplosion() {}
    fun onHurt() {}
    fun onGameOver() {}
    fun onBossCharge(level: Float, pan: Float) {}
    fun onSpatialBuzz(gainByKind: Map<DroneKind, Pair<Float, Float>>) {}
    fun onSpatialBuzzArrays(gains: FloatArray, pans: FloatArray) {}
}

object DroneSimulationConstants {
    const val SECTOR_COUNT = 6
    const val SECTOR_RAD = (Math.PI / 3.0).toFloat()
    const val TWO_PI = (Math.PI * 2.0).toFloat()
    const val MAX_PLAYER_HP = 500
    const val MAG_SIZE = 25
    const val INITIAL_SPARE_AMMO = 200
    const val WAVE_SPARE_BONUS = 50
    const val KILL_SPARE_BONUS = 5
    const val RELOAD_DURATION_SEC = 0.80f
    const val AUTO_RELOAD_DELAY_SEC = 0.15f
    const val FIRE_INTERVAL_SEC = 0.32f
    const val ENEMY_FIRE_INTERVAL_SEC = 2.0f
    const val ENEMY_TELEGRAPH_SEC = 0.70f
    const val ENEMY_SHOT_FLIGHT_SEC = 1.70f
    const val BOSS_SHOT_FLIGHT_SEC = 1.25f
    const val BOSS_CHARGE_MIN_SEC = 3.0f
    const val BOSS_CHARGE_MAX_SEC = 6.0f
    const val SWAY_AMPLITUDE_M = 0.25f
    const val SWAY_CYCLE_SEC = 10.0f
    const val HOVER_AMPLITUDE_M = 0.10f
    const val HOVER_CYCLE_SEC = 7.0f
    const val HIP_FIRE_SPREAD = 0.012f
    const val SCOPE_ZOOM_FACTOR = 2.5f
    const val SCOPE_TRANSITION_SEC = 0.55f
    const val BULLET_MIN_DMG = 10
    const val BULLET_MAX_DMG = 15
    const val ACCURACY_MIN = 0.35f
    const val ACCURACY_MAX = 0.75f
    const val DIST_LONG_M = 14.0f
    const val DIST_VERY_CLOSE_M = 3.6f

    /**
     * Converts a desired screen-height ratio at [distanceMeters] into a local cloud scale
     * so every device gets identical relative visual sizing across all 5 tiers.
     */
    fun computeCloudScale(
        tier: DistanceTier,
        kind: DroneKind,
        distanceMeters: Float,
        verticalFovDeg: Float,
    ): Float {
        val halfTan = tan(Math.toRadians((verticalFovDeg.coerceIn(25f, 120f) * 0.5f).toDouble())).toFloat()
        val frustumHeightAtDist = 2f * distanceMeters * halfTan
        // Canonical particle-cloud vertical height for standard drone is ~0.64 local units.
        val rawFrac = (tier.targetScreenHeightFrac * kind.cloudSizeMultiplier).coerceIn(0.16f, 0.70f)
        val desiredWorldHeight = frustumHeightAtDist * rawFrac
        return (desiredWorldHeight / 0.64f).coerceIn(0.55f, 5.2f)
    }

    /** Linear distance-based enemy accuracy: 35% at Long (~14 m) to 75% at Very Close (~3.6 m). */
    fun accuracyForDistance(distanceMeters: Float): Float {
        val t = ((DIST_LONG_M - distanceMeters) / (DIST_LONG_M - DIST_VERY_CLOSE_M)).coerceIn(0f, 1f)
        return ACCURACY_MIN + t * (ACCURACY_MAX - ACCURACY_MIN)
    }
}
