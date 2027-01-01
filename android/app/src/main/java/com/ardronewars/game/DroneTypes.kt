package com.ardronewars.game

import com.ardronewars.core.Vec3

enum class DroneKind(
    val displayName: String,
    val minHp: Int,
    val maxHp: Int,
    val minDmg: Int,
    val maxDmg: Int,
    val score: Int,
    val baseScale: Float,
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
    NORMAL(
        displayName = "Normal",
        minHp = 20,
        maxHp = 30,
        minDmg = 10,
        maxDmg = 15,
        score = 100,
        baseScale = 0.70f,
        rotorCount = 4,
        hasChinRails = false,
        hasBossRings = false,
        bodyR = 0.545f,
        bodyG = 0.561f,
        bodyB = 0.573f,
        eyeR = 1.00f,
        eyeG = 0.616f,
        eyeB = 0.180f,
    ),
    GUARD(
        displayName = "Guard",
        minHp = 30,
        maxHp = 45,
        minDmg = 20,
        maxDmg = 25,
        score = 200,
        baseScale = 0.85f,
        rotorCount = 4,
        hasChinRails = true,
        hasBossRings = false,
        bodyR = 0.275f,
        bodyG = 0.322f,
        bodyB = 0.227f,
        eyeR = 1.00f,
        eyeG = 0.231f,
        eyeB = 0.188f,
    ),
    HEXA(
        displayName = "Hexa",
        minHp = 25,
        maxHp = 35,
        minDmg = 12,
        maxDmg = 18,
        score = 150,
        baseScale = 0.80f,
        rotorCount = 6,
        hasChinRails = true,
        hasBossRings = false,
        bodyR = 0.149f,
        bodyG = 0.235f,
        bodyB = 0.314f,
        eyeR = 0.180f,
        eyeG = 0.902f,
        eyeB = 1.00f,
    ),
    BOSS(
        displayName = "Boss",
        minHp = 50,
        maxHp = 50,
        minDmg = 35,
        maxDmg = 35,
        score = 500,
        baseScale = 1.35f,
        rotorCount = 4,
        hasChinRails = true,
        hasBossRings = true,
        bodyR = 0.180f,
        bodyG = 0.141f,
        bodyB = 0.220f,
        eyeR = 0.706f,
        eyeG = 0.298f,
        eyeB = 1.00f,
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
    val sector: Int,
    val angleRad: Float,
    val radiusMeters: Float,
    val home: Vec3,
    val effectiveScale: Float,
    val maxHp: Int,
    var hp: Int,
    var pos: Vec3,
    var px: Float = pos.x,
    var py: Float = pos.y,
    var pz: Float = pos.z,
    val cosAngle: Float = kotlin.math.cos(angleRad),
    val sinAngle: Float = kotlin.math.sin(angleRad),
    var visible: Boolean = false,
    var seen: Boolean = false,
    var ageSec: Float = 0f,
    var warpSpinAngle: Float = 0f,
    var renderScale: Float = 0.01f,
    var flinchSec: Float = 0f,
    var hitFlashSec: Float = 0f,
    var rotorAngle: Float = 0f,
    var ringAngleX: Float = 0f,
    var ringAngleY: Float = 0f,
    var isCharging: Boolean = false,
    var eyeGlowIntensity: Float = 1f,
    var lampLeftOn: Boolean = false,
    var lampRightOn: Boolean = true,
    var smokeAccum: Float = 0f,
    var trailAccum: Float = 0f,
    var chargeAccum: Float = 0f,
)

data class EnemyProjectile(
    val startX: Float,
    val startY: Float,
    val startZ: Float,
    var px: Float,
    var py: Float,
    var pz: Float,
    val damage: Int,
    var progress: Float = 0f,
    var trailAccum: Float = 0f,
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
    val scoped: Boolean = false,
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
    fun onExplosion() {}
    fun onHurt() {}
    fun onGameOver() {}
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
    const val SWAY_AMPLITUDE_M = 0.25f
    const val SWAY_CYCLE_SEC = 10.0f
    const val HOVER_AMPLITUDE_M = 0.10f
    const val HOVER_CYCLE_SEC = 7.0f
    const val HIP_FIRE_SPREAD = 0.012f
    const val SCOPE_ZOOM_FACTOR = 2.5f
    const val BULLET_MIN_DMG = 10
    const val BULLET_MAX_DMG = 15
    val TIER_DISTANCES_M = floatArrayOf(4.5f, 8.0f, 13.0f)
    val TIER_SCALES = floatArrayOf(1.20f, 1.00f, 0.95f)
}
