package com.ardronewars.gl

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import com.ardronewars.game.DroneKind
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure Kotlin OpenGL ES 3.0 animated desert background for the Home screen.
 * Renders a sunlit sky gradient dome, undulating dune terrain with horizon haze,
 * a hovering pure GPU particle-cloud drone, and the PBR Desert Eagle preview.
 */
class HomePreviewRenderer : GLSurfaceView.Renderer {

    private var skyProgram = 0
    private var uSkyTimeLoc = -1
    private var uSkyAspectLoc = -1

    private var litProgram = 0
    private var uMvpLoc = -1
    private var uModelLoc = -1
    private var uBaseColorLoc = -1
    private var uEmissiveLoc = -1
    private var uLightDirLoc = -1
    private var uMetalnessLoc = -1
    private var uFogAmountLoc = -1

    private var skyQuadVao = 0
    private var duneMesh: GpuMesh? = null

    private val textures = ProceduralTextures()
    private val weaponRenderer = WeaponRenderer(textures)
    private val droneCloudRenderer = DroneCloudRenderer()

    private var viewportWidth = 1
    private var viewportHeight = 1
    private var lastFrameNs = 0L
    private var clockSec = 0f

    private val projMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private val droneRoot = FloatArray(16)
    private val partMatrix = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.86f, 0.65f, 0.42f, 1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LESS)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
        GLES30.glFrontFace(GLES30.GL_CCW)

        skyProgram = ShaderUtils.buildProgram(SKY_VERT, SKY_FRAG)
        uSkyTimeLoc = GLES30.glGetUniformLocation(skyProgram, "uTime")
        uSkyAspectLoc = GLES30.glGetUniformLocation(skyProgram, "uAspect")
        skyQuadVao = createFullscreenVao()

        litProgram = ShaderUtils.buildProgram(LIT_VERT, LIT_FRAG)
        uMvpLoc = GLES30.glGetUniformLocation(litProgram, "uMvp")
        uModelLoc = GLES30.glGetUniformLocation(litProgram, "uModel")
        uBaseColorLoc = GLES30.glGetUniformLocation(litProgram, "uBaseColor")
        uEmissiveLoc = GLES30.glGetUniformLocation(litProgram, "uEmissive")
        uLightDirLoc = GLES30.glGetUniformLocation(litProgram, "uLightDir")
        uMetalnessLoc = GLES30.glGetUniformLocation(litProgram, "uMetalness")
        uFogAmountLoc = GLES30.glGetUniformLocation(litProgram, "uFogAmount")

        duneMesh = buildDesertDunes()
        textures.initGl()
        weaponRenderer.initGl()
        droneCloudRenderer.initGl()
        lastFrameNs = 0L
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportWidth = width.coerceAtLeast(1)
        viewportHeight = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        val nowNs = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 1f / 60f else ((nowNs - lastFrameNs) / 1e9).toFloat().coerceIn(0f, 0.05f)
        lastFrameNs = nowNs
        clockSec += dt

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        val aspect = viewportWidth.toFloat() / viewportHeight.toFloat()

        // 1. Desert sky dome
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glUseProgram(skyProgram)
        GLES30.glUniform1f(uSkyTimeLoc, clockSec)
        GLES30.glUniform1f(uSkyAspectLoc, aspect)
        GLES30.glBindVertexArray(skyQuadVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 6)
        GLES30.glBindVertexArray(0)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)

        // 2. Desert dunes + hovering animated drone
        Matrix.perspectiveM(projMatrix, 0, 52f, aspect, 0.1f, 120f)
        val camYaw = sin(clockSec * 0.14f) * 0.18f
        Matrix.setLookAtM(
            viewMatrix, 0,
            sin(camYaw) * 0.5f, 1.35f, 0f,
            0f, 0.85f, -12f,
            0f, 1f, 0f,
        )
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

        GLES30.glUseProgram(litProgram)
        GLES30.glUniform3f(uLightDirLoc, 0.52f, 0.36f, -0.77f)

        duneMesh?.let { dunes ->
            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, 0f, -1.6f, -20f)
            drawPart(dunes, modelMatrix, 0.78f, 0.56f, 0.34f, 0.08f, 0.04f, 0.01f, 0.05f, 0.85f)
        }

        drawPreviewDrone()

        // 3. Foreground PBR Desert Eagle preview
        weaponRenderer.drawPreviewGun(viewportWidth, viewportHeight, clockSec, camFovDeg = 52f)
    }

    private fun drawPreviewDrone() {
        val hoverX = -0.82f + sin(clockSec * 0.65f) * 0.25f
        val hoverY = 0.90f + sin(clockSec * 1.25f) * 0.12f
        val hoverZ = -3.8f
        val yawRad = 0.42f + sin(clockSec * 0.5f) * 0.28f

        droneCloudRenderer.drawPreviewDrone(
            kind = DroneKind.BOSS,
            px = hoverX,
            py = hoverY,
            pz = hoverZ,
            yawRad = yawRad,
            scale = 1.25f,
            vpMatrix = vpMatrix,
            timeSec = clockSec,
            viewportHeight = viewportHeight,
            vFovDeg = 52f,
        )
    }

    private fun drawPart(
        mesh: GpuMesh,
        model: FloatArray,
        br: Float, bg: Float, bb: Float,
        er: Float, eg: Float, eb: Float,
        metal: Float,
        fogAmt: Float,
    ) {
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, model, 0)
        GLES30.glUniformMatrix4fv(uMvpLoc, 1, false, mvpMatrix, 0)
        GLES30.glUniformMatrix4fv(uModelLoc, 1, false, model, 0)
        GLES30.glUniform3f(uBaseColorLoc, br, bg, bb)
        GLES30.glUniform3f(uEmissiveLoc, er, eg, eb)
        GLES30.glUniform1f(uMetalnessLoc, metal)
        GLES30.glUniform1f(uFogAmountLoc, fogAmt)
        mesh.draw()
    }

    private fun buildDesertDunes(): GpuMesh {
        val cols = 42
        val rows = 28
        val width = 62f
        val depth = 46f
        fun heightAt(x: Float, z: Float): Float =
            sin(x * 0.22f + z * 0.11f) * 1.15f +
                sin(x * 0.09f - z * 0.26f) * 1.65f +
                cos(x * 0.48f + z * 0.34f) * 0.28f

        fun normalAt(x: Float, z: Float): FloatArray {
            val e = 0.25f
            val dx = heightAt(x - e, z) - heightAt(x + e, z)
            val dz = heightAt(x, z - e) - heightAt(x, z + e)
            val dy = 2f * e
            val len = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-5f)
            return floatArrayOf(dx / len, dy / len, dz / len)
        }

        val data = ArrayList<Float>((cols - 1) * (rows - 1) * 36)
        fun push(x: Float, z: Float) {
            val y = heightAt(x, z)
            val n = normalAt(x, z)
            data.add(x); data.add(y); data.add(z)
            data.add(n[0]); data.add(n[1]); data.add(n[2])
        }

        for (r in 0 until rows - 1) {
            val z0 = (r.toFloat() / (rows - 1) - 0.5f) * depth
            val z1 = ((r + 1).toFloat() / (rows - 1) - 0.5f) * depth
            for (c in 0 until cols - 1) {
                val x0 = (c.toFloat() / (cols - 1) - 0.5f) * width
                val x1 = ((c + 1).toFloat() / (cols - 1) - 0.5f) * width
                push(x0, z0); push(x0, z1); push(x1, z1)
                push(x0, z0); push(x1, z1); push(x1, z0)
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
        val stride = 6 * Float.SIZE_BYTES
        GLES30.glBindVertexArray(vaos[0])
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbos[0])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, arr.size * Float.SIZE_BYTES, fb, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 3 * Float.SIZE_BYTES)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindVertexArray(0)
        return GpuMesh(vaos[0], vbos[0], arr.size / 6)
    }

    private fun createFullscreenVao(): Int {
        val quad = floatArrayOf(
            -1f, -1f, 1f, -1f, 1f, 1f,
            -1f, -1f, 1f, 1f, -1f, 1f,
        )
        val fb = ByteBuffer.allocateDirect(quad.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(quad)
        fb.position(0)

        val vaos = IntArray(1)
        val vbos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)
        GLES30.glBindVertexArray(vaos[0])
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbos[0])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.size * Float.SIZE_BYTES, fb, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 2 * Float.SIZE_BYTES, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindVertexArray(0)
        return vaos[0]
    }

    companion object {
        private const val SKY_VERT = """#version 300 es
precision highp float;
layout(location = 0) in vec2 aPos;
out vec2 vUv;
void main() {
    vUv = aPos * 0.5 + 0.5;
    gl_Position = vec4(aPos, 0.999, 1.0);
}
"""

        private const val SKY_FRAG = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform float uTime;
uniform float uAspect;
out vec4 fragColor;

void main() {
    float h = clamp(vUv.y, 0.0, 1.0);
    vec3 zenith = vec3(0.18, 0.30, 0.52);
    vec3 midSky = vec3(0.54, 0.55, 0.62);
    vec3 horizon = vec3(0.95, 0.72, 0.46);
    vec3 ground = vec3(0.52, 0.33, 0.18);

    vec3 col = h > 0.42
        ? mix(horizon, mix(midSky, zenith, smoothstep(0.58, 1.0, h)), smoothstep(0.42, 0.78, h))
        : mix(ground, horizon, smoothstep(0.08, 0.42, h));

    // Low golden desert sun
    vec2 sunPos = vec2(0.66, 0.60);
    vec2 delta = (vUv - sunPos) * vec2(uAspect, 1.0);
    float d = length(delta);
    col += vec3(1.0, 0.85, 0.55) * exp(-d * 4.5) * 0.55;
    col += vec3(1.0, 0.96, 0.86) * (1.0 - smoothstep(0.042, 0.065, d));

    // Subtle drifting desert haze bands
    float haze = sin(vUv.x * 9.0 + uTime * 0.25) * 0.5 + 0.5;
    col += vec3(0.98, 0.78, 0.50) * exp(-abs(h - 0.44) * 14.0) * (0.08 + 0.05 * haze);

    fragColor = vec4(col, 1.0);
}
"""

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
precision mediump float;
in vec3 vNormal;
in vec3 vWorldPos;
uniform vec3 uBaseColor;
uniform vec3 uEmissive;
uniform vec3 uLightDir;
uniform float uMetalness;
uniform float uFogAmount;
out vec4 fragColor;

void main() {
    vec3 n = normalize(vNormal);
    vec3 l = normalize(uLightDir);
    vec3 v = normalize(-vWorldPos);
    float diff = max(dot(n, l), 0.0);
    float hemi = 0.5 + 0.5 * n.y;
    vec3 hVec = normalize(l + v);
    float spec = pow(max(dot(n, hVec), 0.0), mix(14.0, 44.0, uMetalness)) * (0.18 + 0.50 * uMetalness);
    vec3 lit = uBaseColor * (0.34 + 0.22 * hemi + 0.68 * diff) + vec3(1.0, 0.86, 0.68) * spec + uEmissive;
    float dist = length(vWorldPos);
    float fog = clamp((dist - 10.0) / 36.0, 0.0, 1.0) * uFogAmount;
    vec3 fogColor = vec3(0.92, 0.70, 0.45);
    vec3 outCol = mix(lit, fogColor, fog);
    fragColor = vec4(clamp(outCol, 0.0, 1.0), 1.0);
}
"""
    }
}
