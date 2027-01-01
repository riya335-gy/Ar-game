package com.ardronewars.gl

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.ardronewars.core.Vec3
import com.ardronewars.sensor.OrientationTracker
import com.ardronewars.sensor.SensorStatus
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.atan2
import kotlin.math.hypot

data class CubeTelemetry(
    val azimuthFromCenterDeg: Float,
    val elevationFromCenterDeg: Float,
    val inFront: Boolean,
    val distanceMeters: Float,
)

/**
 * Pure Kotlin OpenGL ES 3.0 renderer for Phase 1.
 * Clears to transparent alpha so the live CameraX preview shows underneath,
 * and renders one solid world-locked 0.85 m cube at (0, 0, -4.5 m).
 */
class WorldCubeRenderer(
    private val orientationTracker: OrientationTracker,
    private val onTelemetry: (CubeTelemetry) -> Unit,
) : GLSurfaceView.Renderer {

    @Volatile
    private var verticalFovDeg: Float = 55f

    private var programId: Int = 0
    private var vaoId: Int = 0
    private var vboId: Int = 0
    private var uMvpLoc: Int = -1
    private var uModelLoc: Int = -1
    private var uLightDirLoc: Int = -1

    private var viewportWidth: Int = 1
    private var viewportHeight: Int = 1

    private val projectionMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)

    private var lastTelemetryNs: Long = 0L

    fun setVerticalFovDegrees(fovDeg: Float) {
        verticalFovDeg = fovDeg.coerceIn(10f, 150f)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LESS)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
        GLES30.glFrontFace(GLES30.GL_CCW)

        programId = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        uMvpLoc = GLES30.glGetUniformLocation(programId, "uMvp")
        uModelLoc = GLES30.glGetUniformLocation(programId, "uModel")
        uLightDirLoc = GLES30.glGetUniformLocation(programId, "uLightDir")

        setupCubeBuffers()

        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, CUBE_WORLD_POS.x, CUBE_WORLD_POS.y, CUBE_WORLD_POS.z)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportWidth = width.coerceAtLeast(1)
        viewportHeight = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        val snapshot = orientationTracker.snapshot
        // Never draw a fake-locked cube when hardware gyroscope is missing.
        if (snapshot.status is SensorStatus.NoGyroscope) {
            return
        }

        val aspect = viewportWidth.toFloat() / viewportHeight.toFloat()
        Matrix.perspectiveM(projectionMatrix, 0, verticalFovDeg, aspect, 0.05f, 100f)

        // View matrix rotates world points by the inverse of the camera world orientation.
        snapshot.viewQuaternion.toRotationMatrix4(viewMatrix)

        Matrix.multiplyMM(vpMatrix, 0, projectionMatrix, 0, viewMatrix, 0)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)

        GLES30.glUseProgram(programId)
        GLES30.glUniformMatrix4fv(uMvpLoc, 1, false, mvpMatrix, 0)
        GLES30.glUniformMatrix4fv(uModelLoc, 1, false, modelMatrix, 0)
        GLES30.glUniform3f(uLightDirLoc, 0.45f, 0.80f, 0.40f)

        GLES30.glBindVertexArray(vaoId)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, VERTEX_COUNT)
        GLES30.glBindVertexArray(0)

        val nowNs = System.nanoTime()
        if (nowNs - lastTelemetryNs >= TELEMETRY_INTERVAL_NS) {
            lastTelemetryNs = nowNs
            val cubeInCam = snapshot.viewQuaternion.rotate(CUBE_WORLD_POS)
            val az = Math.toDegrees(atan2(cubeInCam.x.toDouble(), -cubeInCam.z.toDouble())).toFloat()
            val horiz = hypot(cubeInCam.x.toDouble(), cubeInCam.z.toDouble())
            val el = Math.toDegrees(atan2(cubeInCam.y.toDouble(), horiz)).toFloat()
            val dist = hypot(horiz, cubeInCam.y.toDouble()).toFloat()
            onTelemetry(
                CubeTelemetry(
                    azimuthFromCenterDeg = az,
                    elevationFromCenterDeg = el,
                    inFront = cubeInCam.z < 0f,
                    distanceMeters = dist,
                )
            )
        }
    }

    private fun setupCubeBuffers() {
        val data = buildCubeVertexData(CUBE_SIZE_METERS * 0.5f)
        val buffer: FloatBuffer = ByteBuffer.allocateDirect(data.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(data)
        buffer.position(0)

        val vaos = IntArray(1)
        val vbos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)
        vaoId = vaos[0]
        vboId = vbos[0]

        val strideBytes = FLOATS_PER_VERTEX * Float.SIZE_BYTES

        GLES30.glBindVertexArray(vaoId)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            data.size * Float.SIZE_BYTES,
            buffer,
            GLES30.GL_STATIC_DRAW,
        )

        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, strideBytes, 0)

        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(
            1, 3, GLES30.GL_FLOAT, false, strideBytes, 3 * Float.SIZE_BYTES
        )

        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(
            2, 2, GLES30.GL_FLOAT, false, strideBytes, 6 * Float.SIZE_BYTES
        )

        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribPointer(
            3, 3, GLES30.GL_FLOAT, false, strideBytes, 8 * Float.SIZE_BYTES
        )

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindVertexArray(0)
    }

    private fun buildCubeVertexData(h: Float): FloatArray {
        val out = ArrayList<Float>(VERTEX_COUNT * FLOATS_PER_VERTEX)

        fun pushFace(
            p0: FloatArray, p1: FloatArray, p2: FloatArray, p3: FloatArray,
            n: FloatArray, c: FloatArray,
        ) {
            val verts = arrayOf(p0, p1, p2, p0, p2, p3)
            val uvs = arrayOf(
                floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 1f),
                floatArrayOf(0f, 0f), floatArrayOf(1f, 1f), floatArrayOf(0f, 1f),
            )
            for (i in verts.indices) {
                val p = verts[i]; val uv = uvs[i]
                out.add(p[0]); out.add(p[1]); out.add(p[2])
                out.add(n[0]); out.add(n[1]); out.add(n[2])
                out.add(uv[0]); out.add(uv[1])
                out.add(c[0]); out.add(c[1]); out.add(c[2])
            }
        }

        pushFace(floatArrayOf(-h, -h, h), floatArrayOf(h, -h, h), floatArrayOf(h, h, h), floatArrayOf(-h, h, h), floatArrayOf(0f, 0f, 1f), floatArrayOf(0.92f, 0.58f, 0.18f))
        pushFace(floatArrayOf(h, -h, -h), floatArrayOf(-h, -h, -h), floatArrayOf(-h, h, -h), floatArrayOf(h, h, -h), floatArrayOf(0f, 0f, -1f), floatArrayOf(0.26f, 0.56f, 0.80f))
        pushFace(floatArrayOf(h, -h, h), floatArrayOf(h, -h, -h), floatArrayOf(h, h, -h), floatArrayOf(h, h, h), floatArrayOf(1f, 0f, 0f), floatArrayOf(0.84f, 0.30f, 0.24f))
        pushFace(floatArrayOf(-h, -h, -h), floatArrayOf(-h, -h, h), floatArrayOf(-h, h, h), floatArrayOf(-h, h, -h), floatArrayOf(-1f, 0f, 0f), floatArrayOf(0.38f, 0.64f, 0.38f))
        pushFace(floatArrayOf(-h, h, h), floatArrayOf(h, h, h), floatArrayOf(h, h, -h), floatArrayOf(-h, h, -h), floatArrayOf(0f, 1f, 0f), floatArrayOf(0.90f, 0.78f, 0.44f))
        pushFace(floatArrayOf(-h, -h, -h), floatArrayOf(h, -h, -h), floatArrayOf(h, -h, h), floatArrayOf(-h, -h, h), floatArrayOf(0f, -1f, 0f), floatArrayOf(0.34f, 0.38f, 0.44f))

        return out.toFloatArray()
    }

    private fun buildProgram(vertexSource: String, fragmentSource: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertexSource)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vs)
        GLES30.glAttachShader(program, fs)
        GLES30.glLinkProgram(program)

        val linkStatus = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(program)
            GLES30.glDeleteProgram(program)
            throw IllegalStateException("OpenGL ES 3.0 link failed: $log")
        }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)

        val compileStatus = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, compileStatus, 0)
        if (compileStatus[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            throw IllegalStateException("OpenGL ES 3.0 shader compile failed: $log")
        }
        return shader
    }

    companion object {
        private const val FLOATS_PER_VERTEX = 11
        private const val VERTEX_COUNT = 36
        private const val CUBE_SIZE_METERS = 0.85f
        private const val TELEMETRY_INTERVAL_NS = 100_000_000L
        private val CUBE_WORLD_POS = Vec3(0f, 0f, -4.5f)

        private const val VERTEX_SHADER = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;
layout(location = 3) in vec3 aColor;

uniform mat4 uMvp;
uniform mat4 uModel;

out vec3 vNormal;
out vec2 vUv;
out vec3 vColor;

void main() {
    vNormal = mat3(uModel) * aNormal;
    vUv = aUv;
    vColor = aColor;
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

        private const val FRAGMENT_SHADER = """#version 300 es
precision highp float;

in vec3 vNormal;
in vec2 vUv;
in vec3 vColor;

uniform vec3 uLightDir;

out vec4 fragColor;

void main() {
    vec3 n = normalize(vNormal);
    vec3 l = normalize(uLightDir);
    float diff = max(dot(n, l), 0.0);
    float hemi = 0.5 + 0.5 * n.y;
    vec3 lit = vColor * (0.28 + 0.24 * hemi + 0.62 * diff);

    vec2 edgeDist = min(vUv, 1.0 - vUv);
    float minEdge = min(edgeDist.x, edgeDist.y);
    float border = 1.0 - smoothstep(0.035, 0.055, minEdge);

    vec2 centerDist = abs(vUv - vec2(0.5));
    float hTick = step(centerDist.y, 0.012) * step(centerDist.x, 0.14);
    float vTick = step(centerDist.x, 0.012) * step(centerDist.y, 0.14);
    float crossMark = max(hTick, vTick);

    vec3 finalRgb = mix(lit, vec3(0.06, 0.07, 0.09), border * 0.85);
    finalRgb = mix(finalRgb, vec3(1.0, 0.96, 0.88), crossMark * 0.80);

    fragColor = vec4(finalRgb, 1.0);
}
"""
    }
}
