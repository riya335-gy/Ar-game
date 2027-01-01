package com.ardronewars.gl

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.ardronewars.game.DroneEntity
import com.ardronewars.game.DroneKind
import com.ardronewars.game.DroneSimulation
import com.ardronewars.game.DroneSimulationConstants
import com.ardronewars.sensor.OrientationTracker
import com.ardronewars.sensor.SensorStatus
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.atan
import kotlin.math.tan

/**
 * Transparent OpenGL ES 3.0 renderer for AR DRONE WARS.
 * - Pure GPU-driven particle-cloud drones (ZERO solid drone meshes!)
 * - GPU-evaluated enemy projectiles & curved trails
 * - Spawn-once GPU parametric particles (explosions, sparks, smoke, tracers)
 * - World-space billboarded HP bars + Boss 3-6 s energy charge arc
 * - Unified 0.55 s cubic-eased cinematic sniper scope transition synchronized across
 *   OpenGL FOV, CameraX zoomRatio, weapon tuck/fade, scope ring, and crosshair crossfade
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

    private var cachedBaseFov = -1f
    private var cachedBaseHalfTan = 0.5f

    // Continuous linear scope timer [0..1] advancing at dt / 0.55 s.
    private var scopeTimer = 0f
    private var currentFovDeg = 55f

    private var uiProgramId = 0
    private var uUiMvpLoc = -1
    private var uUiColorLoc = -1

    private var viewportWidth = 1
    private var viewportHeight = 1
    private var lastFrameNs = 0L

    private val textures = ProceduralTextures()
    private val weaponRenderer = WeaponRenderer(textures)
    private val droneCloudRenderer = DroneCloudRenderer()

    private lateinit var quadMesh: GpuMesh

    private val projMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private val billboardRoot = FloatArray(16)
    private val partMatrix = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)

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

        uiProgramId = ShaderUtils.buildProgram(BAR_VERT, BAR_FRAG)
        uUiMvpLoc = GLES30.glGetUniformLocation(uiProgramId, "uMvp")
        uUiColorLoc = GLES30.glGetUniformLocation(uiProgramId, "uColor")

        quadMesh = MeshLibrary.createUnitQuad()
        textures.initGl()
        weaponRenderer.initGl()
        droneCloudRenderer.initGl()
        particleSystem.initGl()

        simulation.onShotVisual = { weaponRenderer.onShotFired() }
        simulation.onResetVisual = {
            weaponRenderer.reset()
            scopeTimer = 0f
        }

        currentFovDeg = baseVerticalFovDeg
        scopeTimer = 0f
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
        val scopeTarget = simulation.isScoped()

        // Monotonic 0.55 s sniper zoom progress, reversible smoothly from any mid-transition point.
        if (!paused) {
            val step = dtSec / DroneSimulationConstants.SCOPE_TRANSITION_SEC
            scopeTimer = if (scopeTarget) {
                (scopeTimer + step).coerceAtMost(1f)
            } else {
                (scopeTimer - step).coerceAtLeast(0f)
            }
        }
        val scopeEased = cubicEaseInOut(scopeTimer)

        val effectiveBaseFov = (baseVerticalFovDeg + fovTrimDeg).coerceIn(15f, 150f)
        if (effectiveBaseFov != cachedBaseFov) {
            cachedBaseFov = effectiveBaseFov
            cachedBaseHalfTan = tan((effectiveBaseFov * 0.5f) * DEG_TO_RAD).coerceAtLeast(0.05f)
        }

        // Interpolate linearly in magnification space so CameraX scale & OpenGL FOV never drift.
        val zoomRatio = 1f + scopeEased * (DroneSimulationConstants.SCOPE_ZOOM_FACTOR - 1f)
        val currentHalfTan = cachedBaseHalfTan / zoomRatio
        currentFovDeg = (2.0 * atan(currentHalfTan.toDouble())).toFloat() * RAD_TO_DEG

        simulation.updateScopeTelemetry(
            zoomRatio = zoomRatio,
            scopeProgress = scopeEased,
            recoilAmount = weaponRenderer.getRecoilAmount(),
            baseFovDeg = effectiveBaseFov,
        )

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

        val drones = simulation.drones
        val simTime = simulation.clockSec

        // Pass 1 & 2: Pure GPU-driven particle-cloud drones (matte alpha + additive glow).
        droneCloudRenderer.drawDrones(
            drones = drones,
            vpMatrix = vpMatrix,
            timeSec = simTime,
            viewportHeight = viewportHeight,
            vFovDeg = currentFovDeg,
        )

        // Pass 3: GPU-evaluated incoming enemy projectiles & curved plasma wakes.
        droneCloudRenderer.drawProjectiles(
            shots = simulation.projectiles,
            vpMatrix = vpMatrix,
            timeSec = simTime,
            viewportHeight = viewportHeight,
            vFovDeg = currentFovDeg,
        )

        // Spawn-once GPU parametric VFX (explosions, hit sparks, tracers, damage smoke).
        particleSystem.draw(
            dt = if (paused) 0f else dtSec,
            vpMatrix = vpMatrix,
            viewportHeight = viewportHeight,
            vFovDeg = currentFovDeg,
        )

        // World-space billboarded HP bars + Boss 3-6 s charge progress bar.
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glUseProgram(uiProgramId)
        snapshot.cameraToWorld.toRotationMatrix4(billboardRoot)
        for (i in drones.indices) {
            val d = drones[i]
            if (!d.visible || d.renderScale < 0.08f) continue
            drawHealthAndChargeBar(d)
        }
        GLES30.glEnable(GLES30.GL_CULL_FACE)

        // Foreground 3D right hand + PBR Desert Eagle (smoothly tucks & fades during 0.55 s scope zoom).
        weaponRenderer.updateAndDraw(
            dt = if (paused) 0f else dtSec,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            camFovDeg = currentFovDeg,
            scopeFactor = scopeEased,
            reloading = simulation.isReloading(),
        )
    }

    private fun drawHealthAndChargeBar(d: DroneEntity) {
        val ratio = (d.hp.toFloat() / d.maxHp.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        val isBoss = d.kind == DroneKind.BOSS
        val barW = (if (isBoss) 0.88f else 0.58f) * d.renderScale
        val barH = (if (isBoss) 0.072f else 0.056f) * d.renderScale
        val offsetY = (if (isBoss) 0.62f else 0.44f) * d.renderScale

        System.arraycopy(billboardRoot, 0, modelMatrix, 0, 16)
        modelMatrix[12] = d.px
        modelMatrix[13] = d.py + offsetY
        modelMatrix[14] = d.pz

        // Backdrop
        drawBarQuad(modelMatrix, 0f, 0f, 0f, barW, barH, 0.06f, 0.07f, 0.09f)

        // HP Fill
        if (ratio > 0f) {
            val innerW = barW * 0.94f * ratio
            val innerH = barH * 0.66f
            val shiftX = -(barW * 0.94f - innerW) * 0.5f
            val fr = if (ratio > 0.5f) (1f - ratio) * 1.8f else 0.96f
            val fg = if (ratio > 0.5f) 0.88f else ratio * 1.7f
            drawBarQuad(modelMatrix, shiftX, 0f, 0.008f, innerW, innerH, fr, fg, 0.24f)
        }

        // Boss 3-6 s energy charge meter directly beneath its HP bar.
        if (isBoss && d.isCharging && d.chargeProgress > 0.01f) {
            val cW = barW * 0.92f
            val cH = barH * 0.46f
            val cY = -(barH * 0.95f)
            drawBarQuad(modelMatrix, 0f, cY, 0f, cW, cH, 0.14f, 0.08f, 0.18f)
            val fillW = cW * 0.96f * d.chargeProgress.coerceIn(0f, 1f)
            val shiftX = -(cW * 0.96f - fillW) * 0.5f
            val cr = 1.0f
            val cg = 0.52f + 0.44f * d.chargeProgress
            val cb = 0.18f + 0.62f * d.chargeProgress
            drawBarQuad(modelMatrix, shiftX, cY, 0.008f, fillW, cH * 0.68f, cr, cg, cb)
        }
    }

    private fun drawBarQuad(
        root: FloatArray,
        tx: Float, ty: Float, tz: Float,
        sx: Float, sy: Float,
        r: Float, g: Float, b: Float,
    ) {
        Matrix.setIdentityM(partMatrix, 0)
        Matrix.translateM(partMatrix, 0, tx, ty, tz)
        Matrix.scaleM(partMatrix, 0, sx, sy, 1f)
        Matrix.multiplyMM(mvpMatrix, 0, root, 0, partMatrix, 0)
        Matrix.multiplyMM(partMatrix, 0, vpMatrix, 0, mvpMatrix, 0)
        GLES30.glUniformMatrix4fv(uUiMvpLoc, 1, false, partMatrix, 0)
        GLES30.glUniform3f(uUiColorLoc, r, g, b)
        quadMesh.draw()
    }

    private fun cubicEaseInOut(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return if (c < 0.5f) {
            4f * c * c * c
        } else {
            val f = -2f * c + 2f
            1f - (f * f * f) * 0.5f
        }
    }

    companion object {
        private const val RAD_TO_DEG = 57.29578f
        private const val DEG_TO_RAD = 0.017453292f

        private const val BAR_VERT = """#version 300 es
precision highp float;
layout(location = 0) in vec3 aPos;
uniform mat4 uMvp;
void main() {
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

        private const val BAR_FRAG = """#version 300 es
precision mediump float;
uniform vec3 uColor;
out vec4 fragColor;
void main() {
    fragColor = vec4(uColor, 0.92);
}
"""
    }
}
