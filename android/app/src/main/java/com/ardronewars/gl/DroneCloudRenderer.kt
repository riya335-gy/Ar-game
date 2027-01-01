package com.ardronewars.gl

import android.opengl.GLES30
import com.ardronewars.game.DroneEntity
import com.ardronewars.game.DroneKind
import com.ardronewars.game.EnemyProjectile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random

/**
 * Pure GPU-driven particle-cloud drone & projectile renderer (ZERO solid meshes!).
 *
 * - Each `DroneKind` is baked once at GL init into an immutable `GL_STATIC_DRAW` VBO.
 * - Zero per-frame CPU vertex updates or allocations: rotor spinning, idle hover shimmer,
 *   blinking nav beacons, thruster plumes, Boss triple-ring counter-rotation, Boss 3-6 s
 *   inward energy vortex, warp-in coalesce, and directional hit-flinch ripples execute
 *   entirely inside the OpenGL ES 3.0 vertex shader.
 * - Dual-pass rendering keeps dark matte carbon silhouettes crisp against bright sunlit
 *   camera feeds (Pass 0 alpha) while glowing cores, beacons, rings, and rotors pop (Pass 1 additive).
 * - Incoming enemy projectiles and their curved glowing trails are also evaluated purely on the GPU
 *   from a single immutable 30-point static VBO.
 */
class DroneCloudRenderer {

    private class CloudBuffer(
        val vaoId: Int,
        val vboId: Int,
        val vertexCount: Int,
        val hubPositions: FloatArray, // up to 6 rotor hubs (x,y,z) packed flat
    )

    private val clouds = HashMap<DroneKind, CloudBuffer>(4)

    private var droneProgram = 0
    private var uVpLoc = -1
    private var uWorldPosLoc = -1
    private var uYawLoc = -1
    private var uScaleLoc = -1
    private var uTimeLoc = -1
    private var uPointScaleLoc = -1
    private var uPassLoc = -1
    private var uHitFlashLoc = -1
    private var uFlinchLoc = -1
    private var uFlinchDirLoc = -1
    private var uWarpInLoc = -1
    private var uChargeLoc = -1
    private var uEyeGlowLoc = -1
    private var uHpRatioLoc = -1
    private var uSeedLoc = -1
    private var uHubsLoc = -1
    private var uEyeColorLoc = -1

    // Immutable static VBO for GPU-evaluated enemy projectile orbs & curved glowing trails.
    private var shotProgram = 0
    private var shotVao = 0
    private var shotVbo = 0
    private var uShotVpLoc = -1
    private var uShotStartLoc = -1
    private var uShotEndLoc = -1
    private var uShotApexLoc = -1
    private var uShotProgressLoc = -1
    private var uShotIsBossLoc = -1
    private var uShotTimeLoc = -1
    private var uShotPointScaleLoc = -1

    private var lastVpHeight = -1
    private var lastFovDeg = -1f
    private var cachedPointScale = 1f

    private val tmpHubs = FloatArray(18)

    fun initGl() {
        droneProgram = ShaderUtils.buildProgram(DRONE_VERT, DRONE_FRAG)
        uVpLoc = GLES30.glGetUniformLocation(droneProgram, "uVp")
        uWorldPosLoc = GLES30.glGetUniformLocation(droneProgram, "uWorldPos")
        uYawLoc = GLES30.glGetUniformLocation(droneProgram, "uYaw")
        uScaleLoc = GLES30.glGetUniformLocation(droneProgram, "uScale")
        uTimeLoc = GLES30.glGetUniformLocation(droneProgram, "uTime")
        uPointScaleLoc = GLES30.glGetUniformLocation(droneProgram, "uPointScale")
        uPassLoc = GLES30.glGetUniformLocation(droneProgram, "uPass")
        uHitFlashLoc = GLES30.glGetUniformLocation(droneProgram, "uHitFlash")
        uFlinchLoc = GLES30.glGetUniformLocation(droneProgram, "uFlinch")
        uFlinchDirLoc = GLES30.glGetUniformLocation(droneProgram, "uFlinchDir")
        uWarpInLoc = GLES30.glGetUniformLocation(droneProgram, "uWarpIn")
        uChargeLoc = GLES30.glGetUniformLocation(droneProgram, "uCharge")
        uEyeGlowLoc = GLES30.glGetUniformLocation(droneProgram, "uEyeGlow")
        uHpRatioLoc = GLES30.glGetUniformLocation(droneProgram, "uHpRatio")
        uSeedLoc = GLES30.glGetUniformLocation(droneProgram, "uSeed")
        uHubsLoc = GLES30.glGetUniformLocation(droneProgram, "uHubs")
        uEyeColorLoc = GLES30.glGetUniformLocation(droneProgram, "uEyeColor")

        clouds.clear()
        for (kind in DroneKind.entries) {
            clouds[kind] = buildCloudForKind(kind)
        }

        shotProgram = ShaderUtils.buildProgram(SHOT_VERT, SHOT_FRAG)
        uShotVpLoc = GLES30.glGetUniformLocation(shotProgram, "uVp")
        uShotStartLoc = GLES30.glGetUniformLocation(shotProgram, "uStart")
        uShotEndLoc = GLES30.glGetUniformLocation(shotProgram, "uEnd")
        uShotApexLoc = GLES30.glGetUniformLocation(shotProgram, "uApex")
        uShotProgressLoc = GLES30.glGetUniformLocation(shotProgram, "uProgress")
        uShotIsBossLoc = GLES30.glGetUniformLocation(shotProgram, "uIsBoss")
        uShotTimeLoc = GLES30.glGetUniformLocation(shotProgram, "uTime")
        uShotPointScaleLoc = GLES30.glGetUniformLocation(shotProgram, "uPointScale")
        buildProjectileTrailVbo()
    }

    private fun updatePointScale(viewportHeight: Int, vFovDeg: Float): Float {
        if (viewportHeight != lastVpHeight || vFovDeg != lastFovDeg) {
            lastVpHeight = viewportHeight
            lastFovDeg = vFovDeg
            cachedPointScale = viewportHeight * 0.5f / tan(Math.toRadians(vFovDeg * 0.5)).toFloat().coerceAtLeast(0.05f)
        }
        return cachedPointScale
    }

    /** Renders all visible world-locked particle-cloud drones in two ordered passes (matte alpha, then additive glow). */
    fun drawDrones(
        drones: List<DroneEntity>,
        vpMatrix: FloatArray,
        timeSec: Float,
        viewportHeight: Int,
        vFovDeg: Float,
    ) {
        val pointScale = updatePointScale(viewportHeight, vFovDeg)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glDepthMask(false)
        GLES30.glUseProgram(droneProgram)
        GLES30.glUniformMatrix4fv(uVpLoc, 1, false, vpMatrix, 0)
        GLES30.glUniform1f(uTimeLoc, timeSec)
        GLES30.glUniform1f(uPointScaleLoc, pointScale)

        // Pass 0: alpha-blended dark matte carbon/armor shell for crisp contrast against bright camera feeds.
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUniform1f(uPassLoc, 0f)
        for (i in drones.indices) {
            val d = drones[i]
            if (!d.visible || d.renderScale < 0.02f) continue
            drawDroneSingle(d)
        }

        // Pass 1: additive emissive cores, beacons, rotor streaks, thruster plumes & Boss orbital halos.
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE)
        GLES30.glUniform1f(uPassLoc, 1f)
        for (i in drones.indices) {
            val d = drones[i]
            if (!d.visible || d.renderScale < 0.02f) continue
            drawDroneSingle(d)
        }

        GLES30.glBindVertexArray(0)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /** Renders a single hovering particle-cloud drone for the animated Home screen preview. */
    fun drawPreviewDrone(
        kind: DroneKind,
        px: Float, py: Float, pz: Float,
        yawRad: Float,
        scale: Float,
        vpMatrix: FloatArray,
        timeSec: Float,
        viewportHeight: Int,
        vFovDeg: Float,
    ) {
        val cloud = clouds[kind] ?: return
        val pointScale = updatePointScale(viewportHeight, vFovDeg)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glDepthMask(false)
        GLES30.glUseProgram(droneProgram)
        GLES30.glUniformMatrix4fv(uVpLoc, 1, false, vpMatrix, 0)
        GLES30.glUniform1f(uTimeLoc, timeSec)
        GLES30.glUniform1f(uPointScaleLoc, pointScale)
        GLES30.glUniform3f(uWorldPosLoc, px, py, pz)
        GLES30.glUniform1f(uYawLoc, yawRad)
        GLES30.glUniform1f(uScaleLoc, scale)
        GLES30.glUniform1f(uHitFlashLoc, 0f)
        GLES30.glUniform1f(uFlinchLoc, 0f)
        GLES30.glUniform3f(uFlinchDirLoc, 0f, 0f, 1f)
        GLES30.glUniform1f(uWarpInLoc, 1f)
        GLES30.glUniform1f(uChargeLoc, 0.12f + 0.12f * sin(timeSec * 1.4f))
        GLES30.glUniform1f(uEyeGlowLoc, 1.25f + 0.35f * sin(timeSec * 3.8f))
        GLES30.glUniform1f(uHpRatioLoc, 1f)
        GLES30.glUniform1f(uSeedLoc, 2.3f)
        GLES30.glUniform3f(uEyeColorLoc, kind.eyeR, kind.eyeG, kind.eyeB)
        GLES30.glUniform3fv(uHubsLoc, 6, cloud.hubPositions, 0)
        GLES30.glBindVertexArray(cloud.vaoId)

        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUniform1f(uPassLoc, 0f)
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, cloud.vertexCount)

        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE)
        GLES30.glUniform1f(uPassLoc, 1f)
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, cloud.vertexCount)

        GLES30.glBindVertexArray(0)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun drawDroneSingle(d: DroneEntity) {
        val cloud = clouds[d.kind] ?: return
        val yawRad = atan2(-d.px.toDouble(), -d.pz.toDouble()).toFloat()
        val hitFlash = (d.hitFlashSec / 0.10f).coerceIn(0f, 1f)
        val flinch = (d.flinchSec / 0.15f).coerceIn(0f, 1f)
        val hpRatio = (d.hp.toFloat() / d.maxHp.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)

        GLES30.glUniform3f(uWorldPosLoc, d.px, d.py, d.pz)
        GLES30.glUniform1f(uYawLoc, yawRad)
        GLES30.glUniform1f(uScaleLoc, d.renderScale)
        GLES30.glUniform1f(uHitFlashLoc, hitFlash)
        GLES30.glUniform1f(uFlinchLoc, flinch)
        GLES30.glUniform3f(uFlinchDirLoc, d.flinchDirX, d.flinchDirY, d.flinchDirZ)
        GLES30.glUniform1f(uWarpInLoc, d.warpInProgress)
        GLES30.glUniform1f(uChargeLoc, d.chargeProgress)
        GLES30.glUniform1f(uEyeGlowLoc, d.eyeGlowIntensity)
        GLES30.glUniform1f(uHpRatioLoc, hpRatio)
        GLES30.glUniform1f(uSeedLoc, d.seed)
        GLES30.glUniform3f(uEyeColorLoc, d.kind.eyeR, d.kind.eyeG, d.kind.eyeB)
        GLES30.glUniform3fv(uHubsLoc, 6, cloud.hubPositions, 0)

        GLES30.glBindVertexArray(cloud.vaoId)
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, cloud.vertexCount)
    }

    /** Renders all active enemy projectiles and curved glowing wakes purely on the GPU. */
    fun drawProjectiles(
        shots: List<EnemyProjectile>,
        vpMatrix: FloatArray,
        timeSec: Float,
        viewportHeight: Int,
        vFovDeg: Float,
    ) {
        if (shots.isEmpty()) return
        val pointScale = updatePointScale(viewportHeight, vFovDeg)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE)
        GLES30.glDepthMask(false)
        GLES30.glUseProgram(shotProgram)
        GLES30.glUniformMatrix4fv(uShotVpLoc, 1, false, vpMatrix, 0)
        GLES30.glUniform1f(uShotTimeLoc, timeSec)
        GLES30.glUniform1f(uShotPointScaleLoc, pointScale)
        GLES30.glBindVertexArray(shotVao)

        for (i in shots.indices) {
            val s = shots[i]
            GLES30.glUniform3f(uShotStartLoc, s.startX, s.startY, s.startZ)
            GLES30.glUniform3f(uShotEndLoc, s.endX, s.endY, s.endZ)
            GLES30.glUniform3f(uShotApexLoc, s.apexX, s.apexY, s.apexZ)
            GLES30.glUniform1f(uShotProgressLoc, s.progress)
            GLES30.glUniform1f(uShotIsBossLoc, if (s.isBossShot) 1f else 0f)
            GLES30.glDrawArrays(GLES30.GL_POINTS, 0, SHOT_TRAIL_POINTS)
        }

        GLES30.glBindVertexArray(0)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun buildProjectileTrailVbo() {
        // Static attributes: trailFrac (0 head .. 1 tail), seed
        val arr = FloatArray(SHOT_TRAIL_POINTS * 2)
        val rng = Random(4201)
        for (i in 0 until SHOT_TRAIL_POINTS) {
            arr[i * 2] = i.toFloat() / (SHOT_TRAIL_POINTS - 1).toFloat()
            arr[i * 2 + 1] = rng.nextFloat() * 6.283185f
        }
        val fb = ByteBuffer.allocateDirect(arr.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(arr)
        fb.position(0)
        val vaos = IntArray(1)
        val vbos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)
        shotVao = vaos[0]
        shotVbo = vbos[0]
        GLES30.glBindVertexArray(shotVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, shotVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, arr.size * Float.SIZE_BYTES, fb, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 2 * Float.SIZE_BYTES, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindVertexArray(0)
    }

    private fun buildCloudForKind(kind: DroneKind): CloudBuffer {
        val rng = Random(1000 + kind.ordinal * 313)
        val data = ArrayList<Float>(600 * FLOATS_PER_VERTEX)
        tmpHubs.fill(0f)

        fun push(
            x: Float, y: Float, z: Float,
            partType: Float, aux: Float, seed: Float, phase: Float,
            r: Float, g: Float, b: Float,
            sizeWorld: Float, passTag: Float,
        ) {
            data.add(x); data.add(y); data.add(z)
            data.add(partType); data.add(aux); data.add(seed); data.add(phase)
            data.add(r); data.add(g); data.add(b)
            data.add(sizeWorld); data.add(passTag)
        }

        val br = kind.bodyR; val bg = kind.bodyG; val bb = kind.bodyB
        val er = kind.eyeR; val eg = kind.eyeG; val eb = kind.eyeB

        // 1. Matte carbon hull core (flattened ellipsoid cloud, Pass 0 alpha for crisp daytime contrast).
        val hullCount = when (kind) {
            DroneKind.NORMAL -> 88
            DroneKind.HEXA -> 100
            DroneKind.GUARD -> 115
            DroneKind.BOSS -> 165
        }
        val hullRx = if (kind == DroneKind.BOSS) 0.30f else if (kind == DroneKind.GUARD) 0.27f else 0.24f
        val hullRy = if (kind == DroneKind.BOSS) 0.16f else if (kind == DroneKind.GUARD) 0.14f else 0.12f
        val hullRz = if (kind == DroneKind.BOSS) 0.32f else if (kind == DroneKind.GUARD) 0.30f else 0.28f
        for (i in 0 until hullCount) {
            val u = rng.nextFloat() * 2f - 1f
            val theta = rng.nextFloat() * (2f * PI.toFloat())
            val radScale = 0.72f + rng.nextFloat() * 0.30f
            val s = sqrt((1f - u * u).coerceAtLeast(0f))
            val x = s * cos(theta) * hullRx * radScale
            val y = u * hullRy * radScale
            val z = s * sin(theta) * hullRz * radScale
            val shade = 0.65f + (y / hullRy + 1f) * 0.35f
            val r = (br * shade + rng.nextFloat() * 0.04f).coerceIn(0f, 1f)
            val g = (bg * shade + rng.nextFloat() * 0.04f).coerceIn(0f, 1f)
            val b = (bb * shade + rng.nextFloat() * 0.05f).coerceIn(0f, 1f)
            push(x, y, z, 0f, 0f, rng.nextFloat(), theta, r, g, b, 0.072f + rng.nextFloat() * 0.025f, 0f)
        }

        // 2. Top armored canopy ridge (darker graphite motes).
        val crestCount = if (kind == DroneKind.BOSS) 42 else 22
        for (i in 0 until crestCount) {
            val t = (rng.nextFloat() - 0.5f) * 2f
            val x = t * (hullRx * 0.55f)
            val z = (rng.nextFloat() - 0.45f) * (hullRz * 0.9f)
            val y = hullRy * (0.95f + (1f - t * t) * 0.38f)
            val bossSpike = if (kind == DroneKind.BOSS) (1f - t * t) * 0.14f else 0f
            push(x, y + bossSpike, z, 0f, 0f, rng.nextFloat(), i * 0.3f, 0.08f, 0.09f, 0.11f, 0.064f, 0f)
        }

        // 3. Structural arms, rotor shroud halos & spinning rotor blade arcs.
        val armCount = kind.rotorCount
        val armLen = if (kind == DroneKind.BOSS) 0.54f else 0.48f
        val hubArr = FloatArray(18)
        for (n in 0 until armCount) {
            val q = ((n + 0.5f) * (2f * PI.toFloat()) / armCount)
            val tipX = cos(q) * armLen
            val tipZ = sin(q) * armLen
            val tipY = 0.06f
            hubArr[n * 3] = tipX
            hubArr[n * 3 + 1] = tipY
            hubArr[n * 3 + 2] = tipZ

            // Matte arm filament particles
            val segs = 10
            for (s in 1..segs) {
                val f = s.toFloat() / segs.toFloat()
                push(
                    tipX * f + (rng.nextFloat() - 0.5f) * 0.015f,
                    0.02f + f * 0.04f,
                    tipZ * f + (rng.nextFloat() - 0.5f) * 0.015f,
                    0f, 0f, rng.nextFloat(), q,
                    br * 1.1f, bg * 1.1f, bb * 1.15f, 0.052f, 0f,
                )
            }

            // Matte shroud rim around each rotor
            val shroudR = if (kind == DroneKind.BOSS) 0.17f else 0.145f
            val shroudCount = 12
            for (k in 0 until shroudCount) {
                val a = k * (2f * PI.toFloat() / shroudCount)
                push(
                    tipX + cos(a) * shroudR, tipY + 0.01f, tipZ + sin(a) * shroudR,
                    0f, 0f, rng.nextFloat(), a,
                    0.12f, 0.14f, 0.17f, 0.040f, 0f,
                )
            }

            // Spinning rotor blade motes (partType = 1, aux = rotor index, Pass 1 additive shimmer)
            val bladeMotes = 12
            for (k in 0 until bladeMotes) {
                val side = if (k % 2 == 0) 1f else -1f
                val dist = 0.025f + ((k / 2).toFloat() / 6f) * (shroudR - 0.02f)
                val angleOff = (if (k % 4 < 2) 0.10f else -0.10f)
                val rx = tipX + cos(angleOff) * dist * side
                val rz = tipZ + sin(angleOff) * dist * side
                push(
                    rx, tipY + 0.022f, rz,
                    1f, n.toFloat(), rng.nextFloat(), q,
                    0.45f * 0.6f + er * 0.4f,
                    0.65f * 0.6f + eg * 0.4f,
                    0.85f * 0.6f + eb * 0.4f,
                    0.042f, 1f,
                )
            }

            // Downward thruster plasma wisps under each rotor hub (partType = 6, Pass 1 additive)
            for (w in 0 until 4) {
                push(
                    tipX + (rng.nextFloat() - 0.5f) * 0.04f,
                    tipY - 0.02f,
                    tipZ + (rng.nextFloat() - 0.5f) * 0.04f,
                    6f, n.toFloat(), rng.nextFloat(), rng.nextFloat(),
                    er * 0.85f, eg * 0.85f, eb * 0.95f,
                    0.044f, 1f,
                )
            }
        }

        // 4. Optional Guard/Hexa/Boss heavy chin weapon rails (Pass 0 matte).
        if (kind.hasChinRails) {
            for (side in -1..1 step 2) {
                val rx = side * (if (kind == DroneKind.BOSS) 0.22f else 0.16f)
                for (s in 0 until 9) {
                    val f = s / 8f
                    push(
                        rx, -0.09f, 0.04f + f * 0.30f,
                        0f, 0f, rng.nextFloat(), s * 0.2f,
                        0.10f, 0.11f, 0.13f, 0.048f, 0f,
                    )
                }
            }
        }

        // 5. Glowing eye core cluster (partType = 2, Pass 1 additive, intensifies with telegraph & Boss charge).
        val eyeZ = hullRz * 0.98f
        val eyeCount = if (kind == DroneKind.BOSS) 34 else 18
        for (i in 0 until eyeCount) {
            val a = rng.nextFloat() * 2f * PI.toFloat()
            val rad = rng.nextFloat() * (if (kind == DroneKind.BOSS) 0.085f else 0.052f)
            push(
                cos(a) * rad, sin(a) * rad, eyeZ + rng.nextFloat() * 0.025f,
                2f, 0f, rng.nextFloat(), a,
                er, eg, eb,
                if (kind == DroneKind.BOSS) 0.095f else 0.068f, 1f,
            )
        }

        // 6. Blinking left (red) & right (cyan/green) nav beacon clusters (partType = 3, Pass 1 additive).
        for (k in 0 until 4) {
            push(-hullRx * 0.85f, hullRy * 0.72f, -hullRz * 0.45f, 3f, 0f, rng.nextFloat(), k * 0.5f, 1.0f, 0.18f, 0.14f, 0.055f, 1f)
            push(hullRx * 0.85f, hullRy * 0.72f, -hullRz * 0.45f, 3f, 1f, rng.nextFloat(), k * 0.5f, 0.16f, 1.0f, 0.48f, 0.055f, 1f)
        }

        // 7. Ambient shimmering energy shell / inward charge vortex motes (partType = 5, Pass 1 additive).
        val vortexCount = if (kind == DroneKind.BOSS) 96 else 22
        val vortexRad = if (kind == DroneKind.BOSS) 0.82f else 0.44f
        for (i in 0 until vortexCount) {
            val u = rng.nextFloat() * 2f - 1f
            val theta = rng.nextFloat() * 2f * PI.toFloat()
            val rScale = 0.65f + rng.nextFloat() * 0.45f
            val s = sqrt((1f - u * u).coerceAtLeast(0f))
            push(
                s * cos(theta) * vortexRad * rScale,
                u * vortexRad * 0.65f * rScale,
                s * sin(theta) * vortexRad * rScale,
                5f, 0f, rng.nextFloat(), rng.nextFloat() * 6.283f,
                er, eg, eb,
                if (kind == DroneKind.BOSS) 0.052f else 0.036f, 1f,
            )
        }

        // 8. Boss-exclusive 3 counter-rotating tilted orbital particle halos (partType = 4, Pass 1 additive).
        if (kind.hasBossRings) {
            val ringRadii = floatArrayOf(0.58f, 0.68f, 0.78f)
            val ringCounts = intArrayOf(38, 42, 46)
            for (ringIdx in 0..2) {
                val rad = ringRadii[ringIdx]
                val count = ringCounts[ringIdx]
                for (k in 0 until count) {
                    val a = k * (2f * PI.toFloat() / count)
                    val rr = if (ringIdx == 0) 1.0f else if (ringIdx == 1) 0.82f else 0.56f
                    val gg = if (ringIdx == 0) 0.60f else if (ringIdx == 1) 0.36f else 0.24f
                    val bbRing = if (ringIdx == 0) 0.20f else if (ringIdx == 1) 1.0f else 0.96f
                    push(
                        cos(a) * rad, 0f, sin(a) * rad,
                        4f, ringIdx.toFloat(), rng.nextFloat(), a,
                        rr, gg, bbRing,
                        0.056f, 1f,
                    )
                }
            }
        }

        val arr = data.toFloatArray()
        val fb = ByteBuffer.allocateDirect(arr.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(arr)
        fb.position(0)

        val vaos = IntArray(1)
        val vbos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)
        val stride = FLOATS_PER_VERTEX * Float.SIZE_BYTES
        GLES30.glBindVertexArray(vaos[0])
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbos[0])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, arr.size * Float.SIZE_BYTES, fb, GLES30.GL_STATIC_DRAW)

        // location 0: vec3 aLocalPos
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        // location 1: vec4 aPartData (partType, aux, seed, phase)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 4, GLES30.GL_FLOAT, false, stride, 3 * Float.SIZE_BYTES)
        // location 2: vec3 aColor
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 3, GLES30.GL_FLOAT, false, stride, 7 * Float.SIZE_BYTES)
        // location 3: vec2 aSizePass (sizeWorld, passTag)
        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribPointer(3, 2, GLES30.GL_FLOAT, false, stride, 10 * Float.SIZE_BYTES)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindVertexArray(0)
        return CloudBuffer(vaos[0], vbos[0], arr.size / FLOATS_PER_VERTEX, hubArr)
    }

    companion object {
        private const val FLOATS_PER_VERTEX = 12
        private const val SHOT_TRAIL_POINTS = 30

        private const val DRONE_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aLocalPos;
layout(location = 1) in vec4 aPartData; // partType, aux, seed, phase
layout(location = 2) in vec3 aColor;
layout(location = 3) in vec2 aSizePass; // sizeWorld, passTag (0 matte alpha, 1 additive glow)

uniform mat4 uVp;
uniform vec3 uWorldPos;
uniform float uYaw;
uniform float uScale;
uniform float uTime;
uniform float uPointScale;
uniform float uPass;
uniform float uHitFlash;
uniform float uFlinch;
uniform vec3 uFlinchDir;
uniform float uWarpIn;
uniform float uCharge;
uniform float uEyeGlow;
uniform float uHpRatio;
uniform float uSeed;
uniform vec3 uEyeColor;
uniform vec3 uHubs[6];

out vec3 vColor;
out float vAlpha;
out float vSoft;

vec3 rotY(vec3 p, float a) {
    float c = cos(a);
    float s = sin(a);
    return vec3(p.x * c + p.z * s, p.y, -p.x * s + p.z * c);
}

vec3 rotX(vec3 p, float a) {
    float c = cos(a);
    float s = sin(a);
    return vec3(p.x, p.y * c - p.z * s, p.y * s + p.z * c);
}

void main() {
    if (abs(aSizePass.y - uPass) > 0.25) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        gl_PointSize = 0.0;
        vColor = vec3(0.0);
        vAlpha = 0.0;
        vSoft = 0.2;
        return;
    }

    float pType = aPartData.x;
    float aux = aPartData.y;
    float pSeed = aPartData.z;
    float phase = aPartData.w;
    vec3 localP = aLocalPos;
    vec3 col = aColor;
    float alpha = 0.94;
    float sizeMul = 1.0;
    float soft = 0.14;

    if (pType < 0.5) {
        // Matte hull/arm/rail structural motes: subtle living micro-shimmer + damage flicker.
        float shimmer = sin(uTime * 3.1 + pSeed * 25.0 + uSeed) * 0.008;
        localP += normalize(localP + vec3(0.0001)) * shimmer;
        alpha = mix(0.88, 0.96, pSeed);
        if (uHpRatio < 0.5) {
            float dmgPulse = 0.5 + 0.5 * sin(uTime * 18.0 + pSeed * 40.0);
            col = mix(col, vec3(0.95, 0.28, 0.10), dmgPulse * (0.5 - uHpRatio) * 0.65);
        }
        soft = 0.22;
    } else if (pType < 1.5) {
        // Spinning rotor blade arcs around their respective hub (100% GPU rotation!).
        int hIdx = int(clamp(aux + 0.5, 0.0, 5.0));
        vec3 hub = uHubs[hIdx];
        float spin = uTime * 34.0 + aux * 1.4 + uSeed;
        vec3 rel = rotY(localP - hub, spin);
        localP = hub + rel;
        alpha = 0.65 + 0.25 * sin(uTime * 22.0 + pSeed * 18.0);
        sizeMul = 1.05;
        soft = 0.08;
    } else if (pType < 2.5) {
        // Glowing eye core: escalates strongly during telegraph or Boss 3-6 s energy charge!
        float pulse = 1.0 + 0.18 * sin(uTime * (6.0 + 20.0 * uCharge) + pSeed * 12.0);
        localP *= mix(1.0, 1.38, uCharge) * (1.0 + 0.10 * sin(uTime * 9.0 + phase));
        vec3 hotCol = mix(uEyeColor, vec3(1.0, 0.94, 0.80), clamp(uCharge * 0.88, 0.0, 1.0));
        col = hotCol * (0.85 + 0.45 * uEyeGlow) * pulse;
        alpha = clamp(0.78 + 0.22 * uEyeGlow, 0.0, 1.0);
        sizeMul = 1.0 + 0.65 * uCharge;
        soft = 0.04;
    } else if (pType < 3.5) {
        // Blinking navigation beacons (alternating left red / right green-cyan).
        float cycle = fract(uTime * 1.5 + aux * 0.5 + uSeed * 0.3);
        float on = smoothstep(0.0, 0.08, cycle) * (1.0 - smoothstep(0.42, 0.52, cycle));
        alpha = on * 0.95;
        sizeMul = 0.85 + 0.35 * on;
        soft = 0.04;
    } else if (pType < 4.5) {
        // Boss 3 counter-rotating tilted orbital particle halos (accelerate on charge!).
        float speedBoost = 1.0 + uCharge * 3.8;
        if (aux < 0.5) {
            localP = rotY(localP, uTime * 1.6 * speedBoost);
            localP = rotX(localP, 1.570796);
        } else if (aux < 1.5) {
            localP = rotY(localP, -uTime * 2.2 * speedBoost);
            localP = rotX(localP, 0.65 + uTime * 0.7 * speedBoost);
        } else {
            localP = rotX(localP, uTime * 2.6 * speedBoost);
            localP = rotY(localP, uTime * 1.15 * speedBoost);
        }
        col = mix(col, vec3(1.0, 0.86, 0.52), uCharge * 0.65);
        alpha = 0.65 + 0.35 * uCharge;
        sizeMul = 1.0 + 0.38 * uCharge;
        soft = 0.06;
    } else if (pType < 5.5) {
        // Ambient aura shell that spirals RAPIDLY INWARD into the eye core during Boss 3-6 s charge!
        float swirl = uTime * (0.9 + 5.2 * uCharge) + phase;
        vec3 base = rotY(localP, swirl);
        float cycle = fract(uTime * (0.55 + 1.45 * uCharge) + pSeed);
        float pull = mix(0.95 + 0.08 * sin(uTime * 2.4 + phase), 1.0 - cycle, uCharge);
        vec3 eyeTarget = vec3(0.0, 0.0, 0.30);
        localP = mix(eyeTarget, base, clamp(pull, 0.06, 1.08));
        col = mix(col, vec3(1.0, 0.90, 0.62), uCharge * (1.0 - pull) * 0.95);
        alpha = mix(0.28, 0.92 * smoothstep(0.0, 0.2, cycle) * (1.0 - smoothstep(0.8, 1.0, cycle)), uCharge);
        sizeMul = mix(0.85, 1.45, uCharge);
        soft = 0.05;
    } else {
        // Downward thruster plasma plumes looping strictly on the GPU!
        float flow = fract(uTime * 2.6 + phase);
        localP.y -= flow * 0.24;
        localP.x += sin(uTime * 9.0 + pSeed * 20.0) * 0.015 * flow;
        localP.z += cos(uTime * 8.0 + pSeed * 20.0) * 0.015 * flow;
        alpha = (1.0 - flow) * 0.62;
        sizeMul = 0.95 - 0.55 * flow;
        soft = 0.08;
    }

    // Hit flinch directional radial scatter ripple (decays cleanly on GPU via uFlinch).
    if (uFlinch > 0.001) {
        vec3 outDir = normalize(localP + vec3(0.001));
        localP += (outDir * (0.14 + 0.14 * pSeed) + uFlinchDir * 0.12) * uFlinch;
        col = mix(col, vec3(1.0, 0.90, 0.65), uHitFlash * 0.85);
    }

    // Warp-in coalesce swirl from scattered cloud into tight drone formation.
    float invWarp = max(0.0, 1.0 - uWarpIn);
    if (invWarp > 0.001) {
        float warpSwirl = invWarp * 4.5 + pSeed * 3.14;
        localP = rotY(localP * (1.0 + invWarp * 1.9), warpSwirl);
        alpha *= (1.0 - invWarp * 0.6);
    }

    vec3 worldP = uWorldPos + rotY(localP * uScale, uYaw);
    vec4 clipPos = uVp * vec4(worldP, 1.0);
    float dist = max(0.25, clipPos.w);
    gl_PointSize = clamp(aSizePass.x * sizeMul * uScale * uPointScale / dist, 1.6, 46.0);
    gl_Position = clipPos;
    vColor = col;
    vAlpha = alpha;
    vSoft = soft;
}
"""

        private const val DRONE_FRAG = """#version 300 es
precision mediump float;

in vec3 vColor;
in float vAlpha;
in float vSoft;
out vec4 fragColor;

void main() {
    float d = length(gl_PointCoord - vec2(0.5));
    if (d > 0.5 || vAlpha <= 0.01) discard;
    float edge = 1.0 - smoothstep(vSoft, 0.5, d);
    fragColor = vec4(vColor, edge * vAlpha);
}
"""

        private const val SHOT_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec2 aTrail; // x: 0 head .. 1 tail, y: seed angle

uniform mat4 uVp;
uniform vec3 uStart;
uniform vec3 uEnd;
uniform vec3 uApex;
uniform float uProgress;
uniform float uIsBoss;
uniform float uTime;
uniform float uPointScale;

out vec3 vColor;
out float vAlpha;

vec3 quadBezier(vec3 a, vec3 b, vec3 c, float t) {
    float it = 1.0 - t;
    return it * it * a + 2.0 * it * t * b + t * t * c;
}

void main() {
    float frac = aTrail.x;
    float seed = aTrail.y;
    float tailLen = mix(0.20, 0.34, uIsBoss);
    float tSample = uProgress - frac * tailLen;
    if (tSample < 0.0 || tSample > 1.08) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        gl_PointSize = 0.0;
        vColor = vec3(0.0);
        vAlpha = 0.0;
        return;
    }

    vec3 pos = quadBezier(uStart, uApex, uEnd, clamp(tSample, 0.0, 1.05));
    // Subtle spiral energy jitter along trailing wake.
    float jitterR = frac * mix(0.035, 0.095, uIsBoss);
    float ang = seed + uTime * 18.0 - frac * 10.0;
    pos += vec3(cos(ang) * jitterR, sin(ang) * jitterR, 0.0);

    vec4 clipPos = uVp * vec4(pos, 1.0);
    if (clipPos.w <= 0.05) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        gl_PointSize = 0.0;
        vColor = vec3(0.0);
        vAlpha = 0.0;
        return;
    }

    float baseSize = mix(0.16, 0.30, uIsBoss);
    float headBoost = (1.0 - frac);
    float sizeWorld = baseSize * (0.35 + 0.85 * headBoost);
    vec3 stdCol = mix(vec3(1.0, 0.30, 0.08), vec3(1.0, 0.88, 0.55), headBoost * headBoost);
    vec3 bossCol = mix(vec3(0.76, 0.24, 1.0), vec3(1.0, 0.92, 0.65), headBoost * headBoost);

    vColor = mix(stdCol, bossCol, uIsBoss);
    vAlpha = (0.18 + 0.82 * headBoost) * (1.0 - smoothstep(0.85, 1.0, frac) * 0.6);

    float dist = max(0.25, clipPos.w);
    gl_PointSize = clamp(sizeWorld * uPointScale / dist, 2.0, 96.0);
    gl_Position = clipPos;
}
"""

        private const val SHOT_FRAG = """#version 300 es
precision mediump float;

in vec3 vColor;
in float vAlpha;
out vec4 fragColor;

void main() {
    float d = length(gl_PointCoord - vec2(0.5));
    if (d > 0.5 || vAlpha <= 0.01) discard;
    float core = 1.0 - smoothstep(0.0, 0.5, d);
    fragColor = vec4(vColor, core * vAlpha);
}
"""
    }
}
