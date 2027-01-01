package com.ardronewars.gl

import android.opengl.GLES30
import android.opengl.Matrix
import com.ardronewars.core.Vec3
import kotlin.math.acos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random

private data class ShellCasing(
    var x: Float, var y: Float, var z: Float,
    var vx: Float, var vy: Float, var vz: Float,
    var rotX: Float, var rotZ: Float,
    var life: Float,
)

/**
 * Pure Kotlin OpenGL ES 3.0 renderer for the 3D right hand, olive sleeve,
 * and PBR Desert Eagle with red dot sight, recoil, slide blowback, reload tilt,
 * radial muzzle flash + dynamic orange point light, and ejected brass shell casings.
 */
class WeaponRenderer(
    private val textures: ProceduralTextures,
) {
    private val rng = Random(System.nanoTime())

    private var pbrProgramId = 0
    private var uMvpLoc = -1
    private var uModelLoc = -1
    private var uBaseColorLoc = -1
    private var uMetalnessLoc = -1
    private var uRoughnessLoc = -1
    private var uEmissiveLoc = -1
    private var uNormalScaleLoc = -1
    private var uAlphaLoc = -1
    private var uMuzzleLightPosLoc = -1
    private var uMuzzleIntensityLoc = -1
    private var uAlbedoTexLoc = -1
    private var uRoughTexLoc = -1
    private var uNormalTexLoc = -1
    private var uSkyTexLoc = -1

    private var spriteProgramId = 0
    private var uSpriteMvpLoc = -1
    private var uSpriteTexLoc = -1

    // Shared procedural weapon & hand geometry.
    private lateinit var slideMesh: GpuMesh
    private lateinit var frameMesh: GpuMesh
    private lateinit var gripMesh: GpuMesh
    private lateinit var boxMesh: GpuMesh
    private lateinit var sphereMesh: GpuMesh
    private lateinit var torusMesh: GpuMesh
    private lateinit var cylinderMesh: GpuMesh
    private lateinit var discMesh: GpuMesh
    private lateinit var spriteQuad: GpuMesh

    // Live weapon animation state (moves only the gun, never the world).
    private var recoil = 0f
    private var flashTimer = 0f
    private var flashScale = 0.16f
    private var flashRollDeg = 0f

    private val shells = ArrayList<ShellCasing>(12)

    // Pre-allocated scratch matrices.
    private val gunRoot = FloatArray(16)
    private val slideRoot = FloatArray(16)
    private val partLocal = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val weaponProj = FloatArray(16)
    private val muzzleWorldCam = FloatArray(3)
    private val boundTex = IntArray(4) { -1 }

    fun initGl() {
        pbrProgramId = ShaderUtils.buildProgram(PBR_VERT, PBR_FRAG)
        uMvpLoc = GLES30.glGetUniformLocation(pbrProgramId, "uMvp")
        uModelLoc = GLES30.glGetUniformLocation(pbrProgramId, "uModel")
        uBaseColorLoc = GLES30.glGetUniformLocation(pbrProgramId, "uBaseColor")
        uMetalnessLoc = GLES30.glGetUniformLocation(pbrProgramId, "uMetalness")
        uRoughnessLoc = GLES30.glGetUniformLocation(pbrProgramId, "uRoughness")
        uEmissiveLoc = GLES30.glGetUniformLocation(pbrProgramId, "uEmissive")
        uNormalScaleLoc = GLES30.glGetUniformLocation(pbrProgramId, "uNormalScale")
        uAlphaLoc = GLES30.glGetUniformLocation(pbrProgramId, "uAlpha")
        uMuzzleLightPosLoc = GLES30.glGetUniformLocation(pbrProgramId, "uMuzzleLightPos")
        uMuzzleIntensityLoc = GLES30.glGetUniformLocation(pbrProgramId, "uMuzzleIntensity")
        uAlbedoTexLoc = GLES30.glGetUniformLocation(pbrProgramId, "uAlbedoTex")
        uRoughTexLoc = GLES30.glGetUniformLocation(pbrProgramId, "uRoughTex")
        uNormalTexLoc = GLES30.glGetUniformLocation(pbrProgramId, "uNormalTex")
        uSkyTexLoc = GLES30.glGetUniformLocation(pbrProgramId, "uSkyTex")

        spriteProgramId = ShaderUtils.buildProgram(SPRITE_VERT, SPRITE_FRAG)
        uSpriteMvpLoc = GLES30.glGetUniformLocation(spriteProgramId, "uMvp")
        uSpriteTexLoc = GLES30.glGetUniformLocation(spriteProgramId, "uTex")

        // Desert Eagle side profiles (forward, up) matching reference silhouette.
        slideMesh = MeshLibrary.createExtrudedProfileUv(
            pts = arrayOf(
                floatArrayOf(-0.13f, 0f),
                floatArrayOf(0.30f, 0f),
                floatArrayOf(0.30f, 0.055f),
                floatArrayOf(0.27f, 0.085f),
                floatArrayOf(-0.12f, 0.085f),
                floatArrayOf(-0.14f, 0.06f),
            ),
            width = 0.058f,
        )
        frameMesh = MeshLibrary.createExtrudedProfileUv(
            pts = arrayOf(
                floatArrayOf(-0.12f, 0f),
                floatArrayOf(0.27f, 0f),
                floatArrayOf(0.25f, -0.035f),
                floatArrayOf(0.06f, -0.04f),
                floatArrayOf(-0.06f, -0.045f),
            ),
            width = 0.052f,
        )
        gripMesh = MeshLibrary.createExtrudedProfileUv(
            pts = arrayOf(
                floatArrayOf(-0.12f, 0f),
                floatArrayOf(0.02f, -0.02f),
                floatArrayOf(-0.035f, -0.21f),
                floatArrayOf(-0.125f, -0.20f),
                floatArrayOf(-0.095f, -0.06f),
            ),
            width = 0.050f,
        )

        boxMesh = MeshLibrary.createBoxUv(1f, 1f, 1f)
        sphereMesh = MeshLibrary.createSphereUv(1f, slices = 14, stacks = 10)
        torusMesh = MeshLibrary.createTorusUv(1f, 0.20f, radialSegs = 8, tubularSegs = 24)
        cylinderMesh = MeshLibrary.createCylinderUv(1f, 1f, segments = 12)
        discMesh = MeshLibrary.createDiscUv(1f, segments = 22)
        spriteQuad = MeshLibrary.createUnitQuadUv()
        boundTex.fill(-1)
    }

    fun onShotFired() {
        recoil = 1.0f
        flashTimer = 0.065f
        flashScale = 0.14f + rng.nextFloat() * 0.08f
        flashRollDeg = rng.nextFloat() * 360f
        shells.add(
            ShellCasing(
                x = 0.21f, y = -0.07f, z = -0.52f,
                vx = 0.55f + rng.nextFloat() * 0.45f,
                vy = 0.55f + rng.nextFloat() * 0.35f,
                vz = rng.nextFloat() * 0.25f,
                rotX = rng.nextFloat() * 6f,
                rotZ = rng.nextFloat() * 6f,
                life = 0.72f,
            )
        )
    }

    fun reset() {
        recoil = 0f
        flashTimer = 0f
        shells.clear()
    }

    fun getRecoilAmount(): Float = recoil

    fun updateAndDraw(
        dt: Float,
        viewportWidth: Int,
        viewportHeight: Int,
        camFovDeg: Float,
        scopeFactor: Float,
        reloading: Boolean,
    ) {
        recoil *= exp(-9.0f * dt)
        if (recoil < 0.001f) recoil = 0f
        flashTimer = (flashTimer - dt).coerceAtLeast(0f)

        // Update ejected brass shell casings in camera space.
        var idx = shells.size - 1
        while (idx >= 0) {
            val s = shells[idx]
            s.life -= dt
            if (s.life <= 0f) {
                shells.removeAt(idx)
            } else {
                s.vy -= 3.2f * dt
                s.x += s.vx * dt
                s.y += s.vy * dt
                s.z += s.vz * dt
                s.rotX += dt * 11f
                s.rotZ += dt * 7f
            }
            idx--
        }

        // Clear depth buffer so the weapon never clips into world drones while rendering over them.
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)

        val aspect = viewportWidth.toFloat() / viewportHeight.coerceAtLeast(1).toFloat()
        Matrix.perspectiveM(weaponProj, 0, camFovDeg, aspect, 0.04f, 10f)

        val scopedHide = scopeFactor >= 0.48f
        val weaponAlpha = (1f - (scopeFactor / 0.48f)).coerceIn(0f, 1f)
        val useBlendForGun = weaponAlpha < 0.995f

        GLES30.glUseProgram(pbrProgramId)
        boundTex.fill(-1)
        bindTexture(0, uAlbedoTexLoc, textures.grimeTexId)
        bindTexture(1, uRoughTexLoc, textures.brushedRoughTexId)
        bindTexture(2, uNormalTexLoc, textures.metalNormalTexId)
        bindTexture(3, uSkyTexLoc, textures.skyEnvTexId)

        val muzzleLightOn = flashTimer > 0f && !scopedHide
        muzzleWorldCam[0] = 0.20f
        muzzleWorldCam[1] = -0.06f + recoil * 0.04f
        muzzleWorldCam[2] = -0.92f
        GLES30.glUniform3f(uMuzzleLightPosLoc, muzzleWorldCam[0], muzzleWorldCam[1], muzzleWorldCam[2])
        GLES30.glUniform1f(uMuzzleIntensityLoc, if (muzzleLightOn) 3.8f * weaponAlpha else 0f)

        for (i in shells.indices) {
            val s = shells[i]
            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, s.x, s.y, s.z)
            Matrix.rotateM(modelMatrix, 0, s.rotX * RAD_TO_DEG, 1f, 0f, 0f)
            Matrix.rotateM(modelMatrix, 0, s.rotZ * RAD_TO_DEG, 0f, 0f, 1f)
            Matrix.scaleM(modelMatrix, 0, 0.0085f, 0.036f, 0.0085f)
            drawPbr(cylinderMesh, modelMatrix, 0.85f, 0.65f, 0.24f, 1.0f, 0.28f, 0f, 0f, 0f, 0.35f, 1f)
        }

        if (scopedHide) return

        // Compensate weapon scale to remain framed consistently across varied phone camera FOVs.
        val k = (tan((camFovDeg * 0.5f) * DEG_TO_RAD) / 0.5206f).coerceIn(0.65f, 1.6f)
        val reloadDrop = if (reloading) 0.095f else 0f
        val reloadRollDeg = if (reloading) 38f else 0f
        val tuckT = (scopeFactor / 0.48f).coerceIn(0f, 1f)
        val kickPitchDeg = Math.toDegrees((recoil * 0.55f).toDouble()).toFloat()

        Matrix.setIdentityM(gunRoot, 0)
        Matrix.translateM(
            gunRoot, 0,
            (0.20f - tuckT * 0.14f) * k,
            (-0.135f - tuckT * 0.18f + recoil * 0.025f - reloadDrop) * k,
            -0.55f + recoil * 0.12f - tuckT * 0.08f,
        )
        Matrix.rotateM(gunRoot, 0, 5.2f * (1f - tuckT), 0f, 1f, 0f)
        Matrix.rotateM(gunRoot, 0, kickPitchDeg - tuckT * 10f, 1f, 0f, 0f)
        Matrix.rotateM(gunRoot, 0, reloadRollDeg, 0f, 0f, 1f)
        Matrix.scaleM(gunRoot, 0, k, k, k)

        if (useBlendForGun) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        }

        // Slide assembly (blows back on every shot!)
        val slideBlowback = recoil * 0.070f
        drawGunGeometry(slideBlowback = slideBlowback, alpha = weaponAlpha)

        // Slide serrations (5 dark ribs on rear slide)
        for (i in 0 until 5) {
            Matrix.setIdentityM(partLocal, 0)
            Matrix.translateM(partLocal, 0, 0f, 0.045f, 0.05f + i * 0.012f)
            Matrix.scaleM(partLocal, 0, 0.068f, 0.048f, 0.005f)
            Matrix.multiplyMM(modelMatrix, 0, slideRoot, 0, partLocal, 0)
            drawPbr(boxMesh, modelMatrix, 0.16f, 0.17f, 0.19f, 0.85f, 0.55f, 0f, 0f, 0f, 0.4f, weaponAlpha)
        }

        // Fixed steel lower frame
        drawPbr(frameMesh, gunRoot, 0.80f, 0.82f, 0.85f, 0.94f, 0.42f, 0f, 0f, 0f, 0.60f, weaponAlpha)

        // Barrel bore muzzle (dark recessed cylinder)
        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, 0f, 0.045f, -0.302f)
        Matrix.rotateM(partLocal, 0, 90f, 1f, 0f, 0f)
        Matrix.scaleM(partLocal, 0, 0.015f, 0.020f, 0.015f)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(cylinderMesh, modelMatrix, 0.12f, 0.13f, 0.15f, 0.82f, 0.62f, 0f, 0f, 0f, 0.4f, weaponAlpha)

        // Trigger guard torus & trigger blade
        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, 0f, -0.050f, -0.045f)
        Matrix.rotateM(partLocal, 0, 90f, 0f, 1f, 0f)
        Matrix.scaleM(partLocal, 0, 0.033f, 0.033f, 0.030f)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(torusMesh, modelMatrix, 0.78f, 0.80f, 0.83f, 0.92f, 0.42f, 0f, 0f, 0f, 0.45f, weaponAlpha)

        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, 0f, -0.045f, -0.040f)
        Matrix.scaleM(partLocal, 0, 0.008f, 0.040f, 0.008f)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(boxMesh, modelMatrix, 0.16f, 0.17f, 0.19f, 0.85f, 0.55f, 0f, 0f, 0f, 0.35f, weaponAlpha)

        // Red dot sight mount base & outer shroud tube
        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, 0f, 0.099f, 0f)
        Matrix.scaleM(partLocal, 0, 0.024f, 0.022f, 0.052f)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(cylinderMesh, modelMatrix, 0.16f, 0.17f, 0.19f, 0.85f, 0.55f, 0f, 0f, 0f, 0.55f, weaponAlpha)

        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, 0f, 0.133f, 0f)
        Matrix.scaleM(partLocal, 0, 0.030f, 0.030f, 0.088f)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(torusMesh, modelMatrix, 0.14f, 0.15f, 0.18f, 0.88f, 0.48f, 0f, 0f, 0f, 0.45f, weaponAlpha)

        // Knurled rubber grip
        bindTexture(2, uNormalTexLoc, textures.knurlNormalTexId)
        drawPbr(gripMesh, gunRoot, 0.11f, 0.11f, 0.12f, 0.0f, 0.92f, 0f, 0f, 0f, 0.85f, weaponAlpha)

        // Right hand + fingers + thumb + wrist + olive tactical sleeve
        bindTexture(1, uRoughTexLoc, textures.organicNoiseTexId)
        bindTexture(2, uNormalTexLoc, textures.organicNoiseTexId)

        // Palm cushion
        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, 0.028f, -0.10f, 0.085f)
        Matrix.scaleM(partLocal, 0, 0.028f, 0.075f, 0.050f)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(sphereMesh, modelMatrix, 0.725f, 0.494f, 0.361f, 0f, 0.68f, 0f, 0f, 0f, 0.25f, weaponAlpha)

        // 3 wrapped fingers around grip
        for (i in 0 until 3) {
            val y = -0.075f - i * 0.036f
            val z = i * 0.012f - 0.005f
            val pts = arrayOf(
                Vec3(0.042f, y, z + 0.075f),
                Vec3(0.035f, y, z - 0.008f),
                Vec3(-0.026f, y, z - 0.012f),
                Vec3(-0.038f, y - 0.004f, z + 0.030f),
            )
            for (j in 0 until 3) {
                drawLimb(pts[j], pts[j + 1], 0.017f - j * 0.001f, 0.725f, 0.494f, 0.361f, 0.68f, weaponAlpha)
            }
        }
        // Trigger finger
        drawLimb(Vec3(0.042f, -0.038f, 0.070f), Vec3(0.040f, -0.035f, -0.012f), 0.016f, 0.725f, 0.494f, 0.361f, 0.68f, weaponAlpha)
        drawLimb(Vec3(0.040f, -0.035f, -0.012f), Vec3(0.012f, -0.048f, -0.048f), 0.014f, 0.725f, 0.494f, 0.361f, 0.68f, weaponAlpha)
        // Thumb along frame side
        drawLimb(Vec3(0.025f, -0.055f, 0.110f), Vec3(-0.033f, -0.020f, 0.075f), 0.021f, 0.725f, 0.494f, 0.361f, 0.68f, weaponAlpha)
        drawLimb(Vec3(-0.033f, -0.020f, 0.075f), Vec3(-0.036f, -0.008f, 0.020f), 0.016f, 0.725f, 0.494f, 0.361f, 0.68f, weaponAlpha)
        // Forearm skin + olive tactical sleeve
        drawLimb(Vec3(0.025f, -0.140f, 0.110f), Vec3(0.090f, -0.250f, 0.270f), 0.043f, 0.725f, 0.494f, 0.361f, 0.68f, weaponAlpha)
        drawLimb(Vec3(0.090f, -0.250f, 0.270f), Vec3(0.220f, -0.450f, 0.560f), 0.064f, 0.290f, 0.322f, 0.196f, 0.94f, weaponAlpha)

        // Glowing red dot inside sight housing
        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, 0f, 0.132f, 0f)
        Matrix.scaleM(partLocal, 0, 0.0029f, 0.0029f, 0.0029f)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(sphereMesh, modelMatrix, 1f, 0.12f, 0.06f, 0f, 0.1f, 2.5f, 0.2f, 0.1f, 0f, weaponAlpha)

        // Translucent cyan tinted red-dot glass lens
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, 0f, 0.133f, 0f)
        Matrix.scaleM(partLocal, 0, 0.027f, 0.027f, 1f)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(discMesh, modelMatrix, 0.40f, 0.80f, 1.0f, 0f, 0.1f, 0.2f, 0.45f, 0.65f, 0f, 0.16f * weaponAlpha)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glDepthMask(true)

        // Additive radial muzzle flash starburst sprite
        if (muzzleLightOn) {
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE)
            GLES30.glDepthMask(false)
            GLES30.glUseProgram(spriteProgramId)
            Matrix.setIdentityM(partLocal, 0)
            Matrix.translateM(partLocal, 0, 0f, 0.045f, -0.37f)
            Matrix.rotateM(partLocal, 0, flashRollDeg, 0f, 0f, 1f)
            Matrix.scaleM(partLocal, 0, flashScale * 1.4f, flashScale * 1.4f, 1f)
            Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
            Matrix.multiplyMM(mvpMatrix, 0, weaponProj, 0, modelMatrix, 0)
            GLES30.glUniformMatrix4fv(uSpriteMvpLoc, 1, false, mvpMatrix, 0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures.muzzleGlowTexId)
            GLES30.glUniform1i(uSpriteTexLoc, 0)
            boundTex[0] = textures.muzzleGlowTexId
            spriteQuad.draw()
            GLES30.glDepthMask(true)
        }
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /** Renders the Desert Eagle floating softly in the right foreground for the animated Home screen. */
    fun drawPreviewGun(
        viewportWidth: Int,
        viewportHeight: Int,
        timeSec: Float,
        camFovDeg: Float = 52f,
    ) {
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        val aspect = viewportWidth.toFloat() / viewportHeight.coerceAtLeast(1).toFloat()
        Matrix.perspectiveM(weaponProj, 0, camFovDeg, aspect, 0.04f, 10f)

        GLES30.glUseProgram(pbrProgramId)
        boundTex.fill(-1)
        bindTexture(0, uAlbedoTexLoc, textures.grimeTexId)
        bindTexture(1, uRoughTexLoc, textures.brushedRoughTexId)
        bindTexture(2, uNormalTexLoc, textures.metalNormalTexId)
        bindTexture(3, uSkyTexLoc, textures.skyEnvTexId)
        GLES30.glUniform3f(uMuzzleLightPosLoc, 0.25f, 0.1f, -0.8f)
        GLES30.glUniform1f(uMuzzleIntensityLoc, 0f)

        Matrix.setIdentityM(gunRoot, 0)
        Matrix.translateM(
            gunRoot, 0,
            0.29f,
            -0.09f + sin(timeSec * 1.4f) * 0.018f,
            -0.56f,
        )
        Matrix.rotateM(gunRoot, 0, -52f + sin(timeSec * 0.7f) * 14f, 0f, 1f, 0f)
        Matrix.rotateM(gunRoot, 0, 5f + sin(timeSec * 1.1f) * 3f, 1f, 0f, 0f)
        Matrix.scaleM(gunRoot, 0, 1.12f, 1.12f, 1.12f)

        drawGunGeometry(slideBlowback = 0f, alpha = 1f)
        drawGunBodyAndSight()
    }

    private fun drawGunGeometry(slideBlowback: Float, alpha: Float) {
        System.arraycopy(gunRoot, 0, slideRoot, 0, 16)
        Matrix.translateM(slideRoot, 0, 0f, 0f, slideBlowback)
        bindTexture(1, uRoughTexLoc, textures.brushedRoughTexId)
        bindTexture(2, uNormalTexLoc, textures.metalNormalTexId)
        drawPbr(slideMesh, slideRoot, 0.82f, 0.84f, 0.86f, 0.96f, 0.38f, 0f, 0f, 0f, 0.65f, alpha)
    }

    private fun drawGunBodyAndSight() {
        for (i in 0 until 5) {
            Matrix.setIdentityM(partLocal, 0)
            Matrix.translateM(partLocal, 0, 0f, 0.045f, 0.05f + i * 0.012f)
            Matrix.scaleM(partLocal, 0, 0.068f, 0.048f, 0.005f)
            Matrix.multiplyMM(modelMatrix, 0, slideRoot, 0, partLocal, 0)
            drawPbr(boxMesh, modelMatrix, 0.16f, 0.17f, 0.19f, 0.85f, 0.55f, 0f, 0f, 0f, 0.4f, 1f)
        }
        drawPbr(frameMesh, gunRoot, 0.80f, 0.82f, 0.85f, 0.94f, 0.42f, 0f, 0f, 0f, 0.60f, 1f)
        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, 0f, 0.045f, -0.302f)
        Matrix.rotateM(partLocal, 0, 90f, 1f, 0f, 0f)
        Matrix.scaleM(partLocal, 0, 0.015f, 0.020f, 0.015f)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(cylinderMesh, modelMatrix, 0.12f, 0.13f, 0.15f, 0.82f, 0.62f, 0f, 0f, 0f, 0.4f, 1f)

        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, 0f, -0.050f, -0.045f)
        Matrix.rotateM(partLocal, 0, 90f, 0f, 1f, 0f)
        Matrix.scaleM(partLocal, 0, 0.033f, 0.033f, 0.030f)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(torusMesh, modelMatrix, 0.78f, 0.80f, 0.83f, 0.92f, 0.42f, 0f, 0f, 0f, 0.45f, 1f)

        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, 0f, -0.045f, -0.040f)
        Matrix.scaleM(partLocal, 0, 0.008f, 0.040f, 0.008f)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(boxMesh, modelMatrix, 0.16f, 0.17f, 0.19f, 0.85f, 0.55f, 0f, 0f, 0f, 0.35f, 1f)

        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, 0f, 0.099f, 0f)
        Matrix.scaleM(partLocal, 0, 0.024f, 0.022f, 0.052f)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(cylinderMesh, modelMatrix, 0.16f, 0.17f, 0.19f, 0.85f, 0.55f, 0f, 0f, 0f, 0.55f, 1f)

        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, 0f, 0.133f, 0f)
        Matrix.scaleM(partLocal, 0, 0.030f, 0.030f, 0.088f)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(torusMesh, modelMatrix, 0.14f, 0.15f, 0.18f, 0.88f, 0.48f, 0f, 0f, 0f, 0.45f, 1f)

        bindTexture(2, uNormalTexLoc, textures.knurlNormalTexId)
        drawPbr(gripMesh, gunRoot, 0.11f, 0.11f, 0.12f, 0.0f, 0.92f, 0f, 0f, 0f, 0.85f, 1f)

        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, 0f, 0.132f, 0f)
        Matrix.scaleM(partLocal, 0, 0.0029f, 0.0029f, 0.0029f)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(sphereMesh, modelMatrix, 1f, 0.12f, 0.06f, 0f, 0.1f, 2.5f, 0.2f, 0.1f, 0f, 1f)

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, 0f, 0.133f, 0f)
        Matrix.scaleM(partLocal, 0, 0.027f, 0.027f, 1f)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(discMesh, modelMatrix, 0.40f, 0.80f, 1.0f, 0f, 0.1f, 0.2f, 0.45f, 0.65f, 0f, 0.16f)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun drawLimb(
        a: Vec3, b: Vec3, r: Float,
        cr: Float, cg: Float, cb: Float, rough: Float,
        alpha: Float = 1f,
    ) {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val dz = b.z - a.z
        val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-5f)
        val nx = dx / len; val ny = dy / len; val nz = dz / len

        // Align local +Y axis to (nx, ny, nz) via axis-angle cross((0,1,0), n) = (nz, 0, -nx).
        val angleDeg = Math.toDegrees(acos(ny.coerceIn(-1f, 1f)).toDouble()).toFloat()
        val ax = nz; val az = -nx
        val aLen = sqrt(ax * ax + az * az)

        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, (a.x + b.x) * 0.5f, (a.y + b.y) * 0.5f, (a.z + b.z) * 0.5f)
        if (aLen > 1e-4f) {
            Matrix.rotateM(partLocal, 0, angleDeg, ax / aLen, 0f, az / aLen)
        } else if (ny < 0f) {
            Matrix.rotateM(partLocal, 0, 180f, 1f, 0f, 0f)
        }
        Matrix.scaleM(partLocal, 0, r, len, r)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(cylinderMesh, modelMatrix, cr, cg, cb, 0f, rough, 0f, 0f, 0f, 0.25f, alpha)

        // Rounded joint caps at both ends.
        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, a.x, a.y, a.z)
        Matrix.scaleM(partLocal, 0, r, r, r)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(sphereMesh, modelMatrix, cr, cg, cb, 0f, rough, 0f, 0f, 0f, 0.20f, alpha)

        Matrix.setIdentityM(partLocal, 0)
        Matrix.translateM(partLocal, 0, b.x, b.y, b.z)
        Matrix.scaleM(partLocal, 0, r, r, r)
        Matrix.multiplyMM(modelMatrix, 0, gunRoot, 0, partLocal, 0)
        drawPbr(sphereMesh, modelMatrix, cr, cg, cb, 0f, rough, 0f, 0f, 0f, 0.20f, alpha)
    }

    private fun drawPbr(
        mesh: GpuMesh,
        model: FloatArray,
        br: Float, bg: Float, bb: Float,
        metal: Float, rough: Float,
        er: Float, eg: Float, eb: Float,
        normalScale: Float,
        alpha: Float,
    ) {
        Matrix.multiplyMM(mvpMatrix, 0, weaponProj, 0, model, 0)
        GLES30.glUniformMatrix4fv(uMvpLoc, 1, false, mvpMatrix, 0)
        GLES30.glUniformMatrix4fv(uModelLoc, 1, false, model, 0)
        GLES30.glUniform3f(uBaseColorLoc, br, bg, bb)
        GLES30.glUniform1f(uMetalnessLoc, metal)
        GLES30.glUniform1f(uRoughnessLoc, rough)
        GLES30.glUniform3f(uEmissiveLoc, er, eg, eb)
        GLES30.glUniform1f(uNormalScaleLoc, normalScale)
        GLES30.glUniform1f(uAlphaLoc, alpha)
        mesh.draw()
    }

    private fun bindTexture(unit: Int, uniformLoc: Int, texId: Int) {
        if (boundTex[unit] == texId) return
        boundTex[unit] = texId
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glUniform1i(uniformLoc, unit)
    }

    companion object {
        private const val RAD_TO_DEG = 57.29578f
        private const val DEG_TO_RAD = 0.017453292f
        private const val PBR_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;

uniform mat4 uMvp;
uniform mat4 uModel;

out vec3 vNormal;
out vec3 vPos;
out vec2 vUv;

void main() {
    vec4 wp = uModel * vec4(aPos, 1.0);
    vPos = wp.xyz;
    vNormal = mat3(uModel) * aNormal;
    vUv = aUv;
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

        private const val PBR_FRAG = """#version 300 es
precision highp float;

in vec3 vNormal;
in vec3 vPos;
in vec2 vUv;

uniform vec3 uBaseColor;
uniform float uMetalness;
uniform float uRoughness;
uniform vec3 uEmissive;
uniform float uNormalScale;
uniform float uAlpha;
uniform vec3 uMuzzleLightPos;
uniform float uMuzzleIntensity;

uniform sampler2D uAlbedoTex;
uniform sampler2D uRoughTex;
uniform sampler2D uNormalTex;
uniform sampler2D uSkyTex;

out vec4 fragColor;

vec3 perturbNormal(vec3 baseN, vec3 pos, vec2 uv, vec3 mapN, float strength) {
    vec3 q1 = dFdx(pos);
    vec3 q2 = dFdy(pos);
    vec2 st1 = dFdx(uv);
    vec2 st2 = dFdy(uv);
    vec3 t = q1 * st2.t - q2 * st1.t;
    vec3 b = -q1 * st2.s + q2 * st1.s;
    float invMax = inversesqrt(max(max(dot(t, t), dot(b, b)), 1e-8));
    t *= invMax;
    b *= invMax;
    vec3 nOffset = (mapN * 2.0 - 1.0) * vec3(strength, strength, 1.0);
    return normalize(t * nOffset.x + b * nOffset.y + baseN * nOffset.z);
}

void main() {
    float grime = texture(uAlbedoTex, vUv).r;
    float rSample = texture(uRoughTex, vUv).r;
    vec3 nSample = texture(uNormalTex, vUv).rgb;

    vec3 n = uNormalScale > 0.01
        ? perturbNormal(normalize(vNormal), vPos, vUv, nSample, uNormalScale * 0.45)
        : normalize(vNormal);
    vec3 v = normalize(-vPos);
    vec3 l = normalize(vec3(0.42, 0.78, 0.48));
    vec3 hVec = normalize(l + v);

    float rough = clamp(uRoughness * (0.65 + 0.70 * rSample), 0.10, 1.0);
    vec3 albedo = uBaseColor * mix(0.86, 1.06, grime);
    vec3 f0 = mix(vec3(0.04), albedo, uMetalness);

    float ndl = max(dot(n, l), 0.0);
    float ndv = max(dot(n, v), 0.001);
    float ndh = max(dot(n, hVec), 0.0);

    // GGX specular approximation
    float a2 = rough * rough * rough * rough;
    float denom = ndh * ndh * (a2 - 1.0) + 1.0;
    float dTerm = a2 / max(3.14159 * denom * denom, 1e-4);
    vec3 fres = f0 + (1.0 - f0) * pow(1.0 - ndv, 5.0);
    vec3 spec = dTerm * fres * ndl * 0.55;

    // Procedural desert sky reflection IBL
    vec3 refl = reflect(-v, n);
    float skyV = clamp(0.5 - refl.y * 0.5, 0.02, 0.98);
    vec3 envColor = texture(uSkyTex, vec2(0.5, skyV)).rgb * mix(1.0, 0.35, rough);
    vec3 ibl = envColor * (fres * mix(0.45, 1.15, uMetalness));

    // Diffuse fill
    float hemi = 0.5 + 0.5 * n.y;
    vec3 diff = albedo * (1.0 - uMetalness) * (0.30 + 0.25 * hemi + 0.75 * ndl);

    // Live muzzle flash orange point light
    vec3 mVec = uMuzzleLightPos - vPos;
    float mDist = length(mVec);
    float mAtten = uMuzzleIntensity / (1.0 + mDist * mDist * 5.0);
    float mNdl = max(dot(n, mVec / max(mDist, 1e-4)), 0.0);
    vec3 muzzleLight = vec3(1.0, 0.62, 0.25) * mAtten * mNdl * (albedo + fres * 1.4);

    vec3 color = diff + spec + ibl + muzzleLight + uEmissive;
    // ACES-like filmic curve
    color = (color * (2.51 * color + 0.03)) / (color * (2.43 * color + 0.59) + 0.14);
    fragColor = vec4(clamp(color, 0.0, 1.0), uAlpha);
}
"""

        private const val SPRITE_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPos;
layout(location = 2) in vec2 aUv;

uniform mat4 uMvp;
out vec2 vUv;

void main() {
    vUv = aUv;
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

        private const val SPRITE_FRAG = """#version 300 es
precision mediump float;

in vec2 vUv;
uniform sampler2D uTex;
out vec4 fragColor;

void main() {
    fragColor = texture(uTex, vUv);
}
"""
    }
}
