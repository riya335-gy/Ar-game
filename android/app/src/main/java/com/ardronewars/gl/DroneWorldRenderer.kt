package com.ardronewars.gl

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.ardronewars.game.DroneEntity
import com.ardronewars.game.DroneSimulation
import com.ardronewars.game.DroneSimulationConstants
import com.ardronewars.sensor.OrientationTracker
import com.ardronewars.sensor.SensorStatus
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * Pure Kotlin OpenGL ES 3.0 transparent renderer for Phase 3.
 * Renders world-locked drones, rotating boss rings, world-space health bars,
 * glowing enemy projectiles, GPU particles, synchronized 2.5x zoom FOV, and the
 * 3D PBR Desert Eagle + right hand + muzzle flash + tumbling brass shell casings.
 */
class DroneWorldRenderer(
    private val orientationTracker: OrientationTracker,
    val simulation: DroneSimulation,
    private val particleSystem: ParticleSystem,
) : GLSurfaceView.Renderer {

    @Volatile
    private var baseVerticalFovDeg: Float = 55f
    @Volatile
    private var fovTrimDeg: Float = 0f
    private var currentFovDeg: Float = 55f
    private var cachedBaseFov = -1f
    private var cachedBaseHalfTan = 0.5f
    private var cachedScopedFov = 25f

    private var meshProgramId = 0
    private var uMvpLoc = -1
    private var uModelLoc = -1
    private var uBaseColorLoc = -1
    private var uEmissiveLoc = -1
    private var uLightDirLoc = -1
    private var uMetalnessLoc = -1

    private var viewportWidth = 1
    private var viewportHeight = 1
    private var lastFrameNs = 0L

    private val textures = ProceduralTextures()
    private val weaponRenderer = WeaponRenderer(textures)

    // Shared procedural meshes (created once per EGL context).
    private lateinit var hullMesh: GpuMesh
    private lateinit var sphereMesh: GpuMesh
    private lateinit var ringMesh: GpuMesh
    private lateinit var thickRingMesh: GpuMesh
    private lateinit var boxMesh: GpuMesh
    private lateinit var coneMesh: GpuMesh
    private lateinit var quadMesh: GpuMesh

    // Pre-allocated scratch matrices (zero per-frame heap churn).
    private val projMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private val droneRoot = FloatArray(16)
    private val partMatrix = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val billboardRoot = FloatArray(16)
    private val barMatrix = FloatArray(16)

    fun setVerticalFovDegrees(fovDeg: Float) {
        baseVerticalFovDeg = fovDeg.coerceIn(10f, 150f)
    }

    fun setFovTrimDegrees(trimDeg: Float) {
        fovTrimDeg = trimDeg.coerceIn(-15f, 15f)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LESS)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
        GLES30.glFrontFace(GLES30.GL_CCW)

        meshProgramId = ShaderUtils.buildProgram(LIT_VERT, LIT_FRAG)
        uMvpLoc = GLES30.glGetUniformLocation(meshProgramId, "uMvp")
        uModelLoc = GLES30.glGetUniformLocation(meshProgramId, "uModel")
        uBaseColorLoc = GLES30.glGetUniformLocation(meshProgramId, "uBaseColor")
        uEmissiveLoc = GLES30.glGetUniformLocation(meshProgramId, "uEmissive")
        uLightDirLoc = GLES30.glGetUniformLocation(meshProgramId, "uLightDir")
        uMetalnessLoc = GLES30.glGetUniformLocation(meshProgramId, "uMetalness")

        hullMesh = MeshLibrary.createSphere(radius = 0.25f, slices = 22, stacks = 14, noiseScale = 0.28f)
        sphereMesh = MeshLibrary.createSphere(radius = 1f, slices = 14, stacks = 10)
        ringMesh = MeshLibrary.createTorus(majorR = 1f, tubeR = 0.06f, radialSegs = 8, tubularSegs = 26)
        thickRingMesh = MeshLibrary.createTorus(majorR = 1f, tubeR = 0.22f, radialSegs = 8, tubularSegs = 22)
        boxMesh = MeshLibrary.createBox(1f, 1f, 1f)
        coneMesh = MeshLibrary.createCone(radius = 0.09f, height = 0.25f, segments = 12)
        quadMesh = MeshLibrary.createUnitQuad()

        textures.initGl()
        weaponRenderer.initGl()
        particleSystem.initGl()

        // Connect simulation events directly to weapon visual animations on GL thread.
        simulation.onShotVisual = { weaponRenderer.onShotFired() }
        simulation.onResetVisual = { weaponRenderer.reset() }

        currentFovDeg = baseVerticalFovDeg
        lastFrameNs = 0L
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportWidth = width.coerceAtLeast(1)
        viewportHeight = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        val nowNs = System.nanoTime()
        val dtSec = if (lastFrameNs == 0L) {
            1f / 60f
        } else {
            ((nowNs - lastFrameNs) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.05f)
        }
        lastFrameNs = nowNs

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        val snapshot = orientationTracker.snapshot
        val trackingActive = snapshot.status !is SensorStatus.NoGyroscope
        val paused = simulation.isPaused()
        val scoped = simulation.isScoped()

        val effectiveBaseFov = (baseVerticalFovDeg + fovTrimDeg).coerceIn(15f, 150f)
        if (effectiveBaseFov != cachedBaseFov) {
            cachedBaseFov = effectiveBaseFov
            cachedBaseHalfTan = tan((effectiveBaseFov * 0.5f) * DEG_TO_RAD).coerceAtLeast(0.05f)
            cachedScopedFov = (2.0 * atan((cachedBaseHalfTan / DroneSimulationConstants.SCOPE_ZOOM_FACTOR).toDouble())).toFloat() * RAD_TO_DEG
        }
        val targetFov = if (scoped) cachedScopedFov else effectiveBaseFov
        currentFovDeg += (targetFov - currentFovDeg) * min(1f, dtSec * 14f)
        val currentHalfTan = tan((currentFovDeg * 0.5f) * DEG_TO_RAD).coerceAtLeast(0.05f)
        val zoomRatio = (cachedBaseHalfTan / currentHalfTan).coerceIn(1f, DroneSimulationConstants.SCOPE_ZOOM_FACTOR + 0.05f)

        simulation.updateCameraZoomTelemetry(zoomRatio, weaponRenderer.getRecoilAmount())

        val aspect = viewportWidth.toFloat() / viewportHeight.toFloat()
        Matrix.perspectiveM(projMatrix, 0, currentFovDeg, aspect, 0.05f, 120f)
        snapshot.viewQuaternion.toRotationMatrix4(viewMatrix)
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

        simulation.step(
            dtSecRaw = dtSec,
            camToWorld = snapshot.cameraToWorld,
            vpMatrix = vpMatrix,
            trackingActive = trackingActive,
        )

        if (!trackingActive) return

        // Draw world-locked drones & enemy projectiles.
        GLES30.glUseProgram(meshProgramId)
        GLES30.glUniform3f(uLightDirLoc, 0.48f, 0.80f, 0.36f)

        val drones = simulation.drones
        var anyVisible = false
        for (i in drones.indices) {
            val d = drones[i]
            if (!d.visible) continue
            anyVisible = true
            drawDrone(d)
        }

        val shots = simulation.projectiles
        for (i in shots.indices) {
            val s = shots[i]
            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, s.px, s.py, s.pz)
            Matrix.scaleM(modelMatrix, 0, 0.065f, 0.065f, 0.065f)
            drawPart(
                sphereMesh,
                modelMatrix,
                baseR = 1.0f, baseG = 0.25f, baseB = 0.12f,
                emR = 2.2f, emG = 0.65f, emB = 0.25f,
                metal = 0.0f,
            )
        }

        // Draw world-space billboarded health bars above visible drones.
        if (anyVisible) {
            GLES30.glDisable(GLES30.GL_CULL_FACE)
            snapshot.cameraToWorld.toRotationMatrix4(billboardRoot)
            for (i in drones.indices) {
                val d = drones[i]
                if (!d.visible || d.renderScale < 0.08f) continue
                drawHealthBar(d)
            }
            GLES30.glEnable(GLES30.GL_CULL_FACE)
        }

        // Draw additive GPU particle cloud (frozen when paused).
        particleSystem.updateAndDraw(
            dt = if (paused) 0f else dtSec,
            vpMatrix = vpMatrix,
            viewportHeight = viewportHeight,
            vFovDeg = currentFovDeg,
        )

        // Draw 3D right hand + PBR Desert Eagle + muzzle flash + shell casings in camera space.
        weaponRenderer.updateAndDraw(
            dt = if (paused) 0f else dtSec,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            camFovDeg = currentFovDeg,
            scoped = scoped,
            reloading = simulation.isReloading(),
        )
    }

    private fun drawDrone(d: DroneEntity) {
        val kind = d.kind
        val flash = (d.hitFlashSec / 0.10f).coerceIn(0f, 1f)
        val br = (kind.bodyR + flash * (1f - kind.bodyR)).coerceIn(0f, 1f)
        val bg = (kind.bodyG + flash * (0.95f - kind.bodyG)).coerceIn(0f, 1f)
        val bb = (kind.bodyB + flash * (0.85f - kind.bodyB)).coerceIn(0f, 1f)

        val yawDeg = atan2(-d.px.toDouble(), -d.pz.toDouble()).toFloat() * RAD_TO_DEG
        val warpDeg = d.warpSpinAngle * RAD_TO_DEG
        val flinchDeg = (d.flinchSec * 3.0f) * RAD_TO_DEG

        Matrix.setIdentityM(droneRoot, 0)
        Matrix.translateM(droneRoot, 0, d.px, d.py, d.pz)
        Matrix.rotateM(droneRoot, 0, yawDeg + warpDeg, 0f, 1f, 0f)
        Matrix.rotateM(droneRoot, 0, flinchDeg, 0f, 0f, 1f)
        Matrix.scaleM(droneRoot, 0, d.renderScale, d.renderScale, d.renderScale)

        Matrix.setIdentityM(partMatrix, 0)
        Matrix.scaleM(partMatrix, 0, 1.0f, 0.55f, 1.15f)
        Matrix.multiplyMM(modelMatrix, 0, droneRoot, 0, partMatrix, 0)
        drawPart(hullMesh, modelMatrix, br, bg, bb, flash * 0.45f, flash * 0.25f, flash * 0.1f, 0.72f)

        Matrix.setIdentityM(partMatrix, 0)
        Matrix.translateM(partMatrix, 0, 0f, 0.10f, 0.02f)
        Matrix.scaleM(partMatrix, 0, 0.13f, 0.078f, 0.169f)
        Matrix.multiplyMM(modelMatrix, 0, droneRoot, 0, partMatrix, 0)
        drawPart(sphereMesh, modelMatrix, 0.16f, 0.18f, 0.21f, 0f, 0f, 0f, 0.85f)

        val eg = d.eyeGlowIntensity
        Matrix.setIdentityM(partMatrix, 0)
        Matrix.translateM(partMatrix, 0, 0f, 0f, 0.28f)
        Matrix.scaleM(partMatrix, 0, 0.06f, 0.06f, 0.06f)
        Matrix.multiplyMM(modelMatrix, 0, droneRoot, 0, partMatrix, 0)
        drawPart(
            sphereMesh, modelMatrix,
            kind.eyeR * 0.35f, kind.eyeG * 0.35f, kind.eyeB * 0.35f,
            kind.eyeR * eg, kind.eyeG * eg, kind.eyeB * eg, 0.0f,
        )

        Matrix.setIdentityM(partMatrix, 0)
        Matrix.translateM(partMatrix, 0, 0f, 0f, 0.27f)
        Matrix.scaleM(partMatrix, 0, 0.078f, 0.078f, 0.08f)
        Matrix.multiplyMM(modelMatrix, 0, droneRoot, 0, partMatrix, 0)
        drawPart(thickRingMesh, modelMatrix, 0.15f, 0.16f, 0.18f, 0f, 0f, 0f, 0.85f)

        val armCount = kind.rotorCount
        val rotorSpinDeg = d.rotorAngle * RAD_TO_DEG
        for (n in 0 until armCount) {
            val q = ((n + 0.5f) * (2f * PI.toFloat()) / armCount)
            val cosQ = cos(q); val sinQ = sin(q)
            val tipX = cosQ * 0.50f; val tipZ = sinQ * 0.50f
            val armDeg = (-q) * RAD_TO_DEG

            Matrix.setIdentityM(partMatrix, 0)
            Matrix.translateM(partMatrix, 0, tipX * 0.5f, 0.02f, tipZ * 0.5f)
            Matrix.rotateM(partMatrix, 0, armDeg, 0f, 1f, 0f)
            Matrix.scaleM(partMatrix, 0, 0.52f, 0.036f, 0.044f)
            Matrix.multiplyMM(modelMatrix, 0, droneRoot, 0, partMatrix, 0)
            drawPart(boxMesh, modelMatrix, br, bg, bb, 0f, 0f, 0f, 0.72f)

            Matrix.setIdentityM(partMatrix, 0)
            Matrix.translateM(partMatrix, 0, tipX, 0.07f, tipZ)
            Matrix.rotateM(partMatrix, 0, 90f, 1f, 0f, 0f)
            Matrix.scaleM(partMatrix, 0, 0.15f, 0.15f, 0.19f)
            Matrix.multiplyMM(modelMatrix, 0, droneRoot, 0, partMatrix, 0)
            drawPart(ringMesh, modelMatrix, br, bg, bb, 0f, 0f, 0f, 0.78f)

            Matrix.setIdentityM(partMatrix, 0)
            Matrix.translateM(partMatrix, 0, tipX, 0.082f, tipZ)
            Matrix.rotateM(partMatrix, 0, rotorSpinDeg + n * 47f, 0f, 1f, 0f)
            Matrix.scaleM(partMatrix, 0, 0.25f, 0.012f, 0.038f)
            Matrix.multiplyMM(modelMatrix, 0, droneRoot, 0, partMatrix, 0)
            drawPart(boxMesh, modelMatrix, 0.12f, 0.13f, 0.15f, 0f, 0f, 0f, 0.65f)
        }

        if (kind.hasChinRails) {
            for (side in -1..1 step 2) {
                Matrix.setIdentityM(partMatrix, 0)
                Matrix.translateM(partMatrix, 0, side * 0.16f, -0.10f, 0.18f)
                Matrix.scaleM(partMatrix, 0, 0.052f, 0.052f, 0.36f)
                Matrix.multiplyMM(modelMatrix, 0, droneRoot, 0, partMatrix, 0)
                drawPart(boxMesh, modelMatrix, 0.16f, 0.17f, 0.20f, 0f, 0f, 0f, 0.85f)
            }
        }

        if (d.lampLeftOn) {
            Matrix.setIdentityM(partMatrix, 0)
            Matrix.translateM(partMatrix, 0, -0.20f, 0.10f, -0.14f)
            Matrix.scaleM(partMatrix, 0, 0.030f, 0.030f, 0.030f)
            Matrix.multiplyMM(modelMatrix, 0, droneRoot, 0, partMatrix, 0)
            drawPart(sphereMesh, modelMatrix, 1f, 0.1f, 0.1f, 1.8f, 0.1f, 0.1f, 0f)
        }
        if (d.lampRightOn) {
            Matrix.setIdentityM(partMatrix, 0)
            Matrix.translateM(partMatrix, 0, 0.20f, 0.10f, -0.14f)
            Matrix.scaleM(partMatrix, 0, 0.030f, 0.030f, 0.030f)
            Matrix.multiplyMM(modelMatrix, 0, droneRoot, 0, partMatrix, 0)
            drawPart(sphereMesh, modelMatrix, 0.1f, 1f, 0.35f, 0.1f, 1.8f, 0.4f, 0f)
        }

        if (kind.hasBossRings) {
            Matrix.setIdentityM(partMatrix, 0)
            Matrix.translateM(partMatrix, 0, 0f, 0.24f, 0f)
            Matrix.multiplyMM(modelMatrix, 0, droneRoot, 0, partMatrix, 0)
            drawPart(coneMesh, modelMatrix, br, bg, bb, 0f, 0f, 0f, 0.80f)

            Matrix.setIdentityM(partMatrix, 0)
            Matrix.rotateM(partMatrix, 0, 90f, 1f, 0f, 0f)
            Matrix.scaleM(partMatrix, 0, 0.56f, 0.56f, 0.36f)
            Matrix.multiplyMM(modelMatrix, 0, droneRoot, 0, partMatrix, 0)
            drawPart(ringMesh, modelMatrix, kind.eyeR * 0.4f, kind.eyeG * 0.4f, kind.eyeB * 0.4f, kind.eyeR * eg, kind.eyeG * eg, kind.eyeB * eg, 0.2f)

            Matrix.setIdentityM(partMatrix, 0)
            Matrix.rotateM(partMatrix, 0, d.ringAngleX * RAD_TO_DEG, 1f, 0f, 0f)
            Matrix.scaleM(partMatrix, 0, 0.62f, 0.62f, 0.24f)
            Matrix.multiplyMM(modelMatrix, 0, droneRoot, 0, partMatrix, 0)
            drawPart(ringMesh, modelMatrix, kind.eyeR * 0.4f, kind.eyeG * 0.4f, kind.eyeB * 0.4f, kind.eyeR * 1.3f, kind.eyeG * 1.3f, kind.eyeB * 1.3f, 0.1f)

            Matrix.setIdentityM(partMatrix, 0)
            Matrix.rotateM(partMatrix, 0, d.ringAngleY * RAD_TO_DEG, 0f, 1f, 0f)
            Matrix.scaleM(partMatrix, 0, 0.72f, 0.72f, 0.22f)
            Matrix.multiplyMM(modelMatrix, 0, droneRoot, 0, partMatrix, 0)
            drawPart(ringMesh, modelMatrix, kind.eyeR * 0.4f, kind.eyeG * 0.4f, kind.eyeB * 0.4f, kind.eyeR * 1.3f, kind.eyeG * 1.3f, kind.eyeB * 1.3f, 0.1f)
        }
    }

    private fun drawHealthBar(d: DroneEntity) {
        val ratio = (d.hp.toFloat() / d.maxHp.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        val barW = 0.56f * d.renderScale
        val barH = 0.068f * d.renderScale
        val offsetY = 0.42f * d.renderScale

        System.arraycopy(billboardRoot, 0, barMatrix, 0, 16)
        barMatrix[12] = d.px
        barMatrix[13] = d.py + offsetY
        barMatrix[14] = d.pz

        Matrix.setIdentityM(partMatrix, 0)
        Matrix.scaleM(partMatrix, 0, barW, barH, 1f)
        Matrix.multiplyMM(modelMatrix, 0, barMatrix, 0, partMatrix, 0)
        drawPart(quadMesh, modelMatrix, 0.06f, 0.07f, 0.08f, 0.04f, 0.05f, 0.06f, 0f)

        if (ratio > 0f) {
            val innerW = barW * 0.94f * ratio
            val innerH = barH * 0.68f
            val shiftX = -(barW * 0.94f - innerW) * 0.5f
            val fr = if (ratio > 0.5f) (1f - ratio) * 1.8f else 0.96f
            val fg = if (ratio > 0.5f) 0.88f else ratio * 1.7f
            val fb = 0.24f

            Matrix.setIdentityM(partMatrix, 0)
            Matrix.translateM(partMatrix, 0, shiftX, 0f, 0.008f)
            Matrix.scaleM(partMatrix, 0, innerW, innerH, 1f)
            Matrix.multiplyMM(modelMatrix, 0, barMatrix, 0, partMatrix, 0)
            drawPart(quadMesh, modelMatrix, fr * 0.2f, fg * 0.2f, fb * 0.2f, fr, fg, fb, 0f)
        }
    }

    private fun drawPart(
        mesh: GpuMesh,
        model: FloatArray,
        baseR: Float, baseG: Float, baseB: Float,
        emR: Float, emG: Float, emB: Float,
        metal: Float,
    ) {
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, model, 0)
        GLES30.glUniformMatrix4fv(uMvpLoc, 1, false, mvpMatrix, 0)
        GLES30.glUniformMatrix4fv(uModelLoc, 1, false, model, 0)
        GLES30.glUniform3f(uBaseColorLoc, baseR, baseG, baseB)
        GLES30.glUniform3f(uEmissiveLoc, emR, emG, emB)
        GLES30.glUniform1f(uMetalnessLoc, metal)
        mesh.draw()
    }

    companion object {
        private const val RAD_TO_DEG = 57.29578f
        private const val DEG_TO_RAD = 0.017453292f
        private const val LIT_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;

uniform mat4 uMvp;
uniform mat4 uModel;

out vec3 vNormal;
out vec3 vWorldPos;

void main() {
    vec4 wp = uModel * vec4(aPos, 1.0);
    vWorldPos = wp.xyz;
    vNormal = mat3(uModel) * aNormal;
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

        private const val LIT_FRAG = """#version 300 es
precision highp float;

in vec3 vNormal;
in vec3 vWorldPos;

uniform vec3 uBaseColor;
uniform vec3 uEmissive;
uniform vec3 uLightDir;
uniform float uMetalness;

out vec4 fragColor;

void main() {
    vec3 n = normalize(vNormal);
    vec3 l = normalize(uLightDir);
    vec3 v = normalize(-vWorldPos);

    float diff = max(dot(n, l), 0.0);
    float hemi = 0.5 + 0.5 * n.y;
    vec3 hVec = normalize(l + v);
    float specPow = mix(14.0, 46.0, uMetalness);
    float spec = pow(max(dot(n, hVec), 0.0), specPow) * (0.25 + 0.55 * uMetalness);
    float rim = pow(1.0 - abs(dot(n, v)), 3.0) * (0.18 + 0.40 * uMetalness);

    vec3 lit = uBaseColor * (0.30 + 0.25 * hemi + 0.65 * diff);
    lit += vec3(1.0, 0.88, 0.72) * spec;
    lit += vec3(1.0, 0.62, 0.28) * rim;
    lit += uEmissive;

    vec3 mapped = lit / (lit + vec3(0.45)) * 1.45;
    fragColor = vec4(clamp(mapped, 0.0, 1.0), 1.0);
}
"""
    }
}
