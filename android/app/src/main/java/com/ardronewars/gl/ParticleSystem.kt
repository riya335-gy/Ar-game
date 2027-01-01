package com.ardronewars.gl

import android.opengl.GLES30
import com.ardronewars.game.GameParticleSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.tan
import kotlin.random.Random

/**
 * 100% GPU-driven spawn-once parametric particle ring buffer (2400 slots).
 *
 * ZERO per-frame CPU particle loops and ZERO full-buffer uploads:
 * - On spawn events (`emit`, `burst`, `smoke`), initial parameters are appended into a tiny
 *   staging ring slice.
 * - Each frame, only newly spawned slots since the previous draw are uploaded via `glBufferSubData`.
 * - Every frame, the OpenGL ES 3.0 vertex shader evaluates closed-form exponential drag,
 *   gravity, scale curve, fade-out, and hardware clip-culling directly from `(uTime - aParams.x)`.
 */
class ParticleSystem : GameParticleSink {

    private val rng = Random(System.nanoTime())

    private var gpuTimeSec = 0f
    private var ringCursor = 0
    private var pendingCount = 0
    private var pendingStartSlot = 0
    private var needsClearGpu = false
    private var hasEverSpawned = false

    private var lastVpHeight = -1
    private var lastFovDeg = -1f
    private var cachedPointScale = 1f

    // Full staging backing store mirrored only on the sparse newly-written ring slice(s).
    private val stagingFloats = FloatArray(MAX_PARTICLES * FLOATS_PER_PARTICLE)
    private val uploadBuffer: FloatBuffer =
        ByteBuffer.allocateDirect(MAX_PARTICLES * FLOATS_PER_PARTICLE * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()

    private var programId = 0
    private var vaoId = 0
    private var vboId = 0
    private var uVpLoc = -1
    private var uTimeLoc = -1
    private var uScaleLoc = -1
    private var uPassModeLoc = -1

    fun initGl() {
        programId = ShaderUtils.buildProgram(PARTICLE_VERT, PARTICLE_FRAG)
        uVpLoc = GLES30.glGetUniformLocation(programId, "uVp")
        uTimeLoc = GLES30.glGetUniformLocation(programId, "uTime")
        uScaleLoc = GLES30.glGetUniformLocation(programId, "uPointScale")
        uPassModeLoc = GLES30.glGetUniformLocation(programId, "uPassMode")

        val vaos = IntArray(1)
        val vbos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)
        vaoId = vaos[0]
        vboId = vbos[0]

        val stride = FLOATS_PER_PARTICLE * Float.SIZE_BYTES
        GLES30.glBindVertexArray(vaoId)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
        // Initialize every slot with spawnTime = -1000 so nothing renders until written.
        for (i in 0 until MAX_PARTICLES) {
            stagingFloats[i * FLOATS_PER_PARTICLE + 9] = -1000f
            stagingFloats[i * FLOATS_PER_PARTICLE + 10] = 0.001f
        }
        uploadBuffer.position(0)
        uploadBuffer.put(stagingFloats, 0, stagingFloats.size)
        uploadBuffer.position(0)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            stagingFloats.size * Float.SIZE_BYTES,
            uploadBuffer,
            GLES30.GL_DYNAMIC_DRAW,
        )

        // location 0: vec3 aOrigin
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        // location 1: vec3 aVelocity
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 3 * Float.SIZE_BYTES)
        // location 2: vec3 aColor
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 3, GLES30.GL_FLOAT, false, stride, 6 * Float.SIZE_BYTES)
        // location 3: vec4 aParams (spawnTime, life, baseSize, gravity)
        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribPointer(3, 4, GLES30.GL_FLOAT, false, stride, 9 * Float.SIZE_BYTES)
        // location 4: vec2 aStyle (dragRate, mode: 0 = additive glow, 1 = alpha smoke/debris)
        GLES30.glEnableVertexAttribArray(4)
        GLES30.glVertexAttribPointer(4, 2, GLES30.GL_FLOAT, false, stride, 13 * Float.SIZE_BYTES)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindVertexArray(0)
        pendingCount = 0
        pendingStartSlot = 0
        hasEverSpawned = false
    }

    override fun emit(
        px: Float, py: Float, pz: Float,
        vx: Float, vy: Float, vz: Float,
        r: Float, g: Float, b: Float,
        size: Float, life: Float, gravity: Float,
    ) {
        emitStyled(px, py, pz, vx, vy, vz, r, g, b, size, life, gravity, dragRate = 1.2f, mode = 0f)
    }

    override fun emitStyled(
        px: Float, py: Float, pz: Float,
        vx: Float, vy: Float, vz: Float,
        r: Float, g: Float, b: Float,
        size: Float, life: Float, gravity: Float,
        dragRate: Float,
        mode: Float,
    ) {
        if (pendingCount == 0) {
            pendingStartSlot = ringCursor
        }
        val slot = ringCursor
        val off = slot * FLOATS_PER_PARTICLE
        stagingFloats[off] = px
        stagingFloats[off + 1] = py
        stagingFloats[off + 2] = pz
        stagingFloats[off + 3] = vx
        stagingFloats[off + 4] = vy
        stagingFloats[off + 5] = vz
        stagingFloats[off + 6] = r
        stagingFloats[off + 7] = g
        stagingFloats[off + 8] = b
        stagingFloats[off + 9] = gpuTimeSec
        stagingFloats[off + 10] = max(0.02f, life)
        stagingFloats[off + 11] = size
        stagingFloats[off + 12] = gravity
        stagingFloats[off + 13] = dragRate.coerceAtLeast(0.001f)
        stagingFloats[off + 14] = mode

        ringCursor = (ringCursor + 1) % MAX_PARTICLES
        if (pendingCount < MAX_PARTICLES) {
            pendingCount++
        }
        hasEverSpawned = true
    }

    override fun burst(
        x: Float, y: Float, z: Float,
        r: Float, g: Float, b: Float,
        count: Int, size: Float, life: Float,
        spread: Float, gravity: Float,
    ) {
        burstStyled(x, y, z, r, g, b, count, size, life, spread, gravity, dragRate = 1.2f, mode = 0f)
    }

    override fun burstStyled(
        x: Float, y: Float, z: Float,
        r: Float, g: Float, b: Float,
        count: Int, size: Float, life: Float,
        spread: Float, gravity: Float,
        dragRate: Float,
        mode: Float,
    ) {
        for (n in 0 until count) {
            val l = life * (0.45f + rng.nextFloat() * 0.55f)
            val vx = (rng.nextFloat() * 2f - 1f) * spread
            val vy = (rng.nextFloat() * 2f - 1f) * spread
            val vz = (rng.nextFloat() * 2f - 1f) * spread
            val jitter = 0.85f + rng.nextFloat() * 0.30f
            emitStyled(
                x, y, z, vx, vy, vz,
                (r * jitter).coerceIn(0f, 1f),
                (g * jitter).coerceIn(0f, 1f),
                (b * jitter).coerceIn(0f, 1f),
                size * (0.75f + rng.nextFloat() * 0.50f),
                l,
                gravity,
                dragRate,
                mode,
            )
        }
    }

    override fun clear() {
        gpuTimeSec = 0f
        ringCursor = 0
        pendingCount = 0
        pendingStartSlot = 0
        hasEverSpawned = false
        needsClearGpu = true
    }

    fun draw(dt: Float, vpMatrix: FloatArray, viewportHeight: Int, vFovDeg: Float) {
        gpuTimeSec += dt

        if (needsClearGpu) {
            needsClearGpu = false
            for (i in 0 until MAX_PARTICLES) {
                stagingFloats[i * FLOATS_PER_PARTICLE + 9] = -1000f
                stagingFloats[i * FLOATS_PER_PARTICLE + 10] = 0.001f
            }
            uploadBuffer.position(0)
            uploadBuffer.put(stagingFloats, 0, stagingFloats.size)
            uploadBuffer.position(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
            GLES30.glBufferSubData(
                GLES30.GL_ARRAY_BUFFER,
                0,
                stagingFloats.size * Float.SIZE_BYTES,
                uploadBuffer,
            )
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
            pendingCount = 0
        }

        // Upload ONLY newly spawned ring slice(s); never iterate existing particles on the CPU.
        if (pendingCount > 0) {
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
            if (pendingCount >= MAX_PARTICLES) {
                uploadSlice(0, MAX_PARTICLES)
            } else {
                val firstPart = minOf(pendingCount, MAX_PARTICLES - pendingStartSlot)
                uploadSlice(pendingStartSlot, firstPart)
                val wrapPart = pendingCount - firstPart
                if (wrapPart > 0) {
                    uploadSlice(0, wrapPart)
                }
            }
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
            pendingCount = 0
        }

        if (!hasEverSpawned) return

        if (viewportHeight != lastVpHeight || vFovDeg != lastFovDeg) {
            lastVpHeight = viewportHeight
            lastFovDeg = vFovDeg
            cachedPointScale = viewportHeight * 0.5f / tan(Math.toRadians(vFovDeg * 0.5)).toFloat().coerceAtLeast(0.05f)
        }

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glDepthMask(false)
        GLES30.glUseProgram(programId)
        GLES30.glUniformMatrix4fv(uVpLoc, 1, false, vpMatrix, 0)
        GLES30.glUniform1f(uTimeLoc, gpuTimeSec)
        GLES30.glUniform1f(uScaleLoc, cachedPointScale)

        GLES30.glBindVertexArray(vaoId)

        // Pass 1: alpha-blended dark smoke & debris (mode == 1.0)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUniform1f(uPassModeLoc, 1.0f)
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, MAX_PARTICLES)

        // Pass 2: additive fire, sparks, tracers & shockwaves (mode == 0.0)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE)
        GLES30.glUniform1f(uPassModeLoc, 0.0f)
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, MAX_PARTICLES)

        GLES30.glBindVertexArray(0)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun uploadSlice(startSlot: Int, count: Int) {
        val floatOffset = startSlot * FLOATS_PER_PARTICLE
        val floatCount = count * FLOATS_PER_PARTICLE
        uploadBuffer.position(0)
        uploadBuffer.put(stagingFloats, floatOffset, floatCount)
        uploadBuffer.position(0)
        GLES30.glBufferSubData(
            GLES30.GL_ARRAY_BUFFER,
            floatOffset * Float.SIZE_BYTES,
            floatCount * Float.SIZE_BYTES,
            uploadBuffer,
        )
    }

    companion object {
        private const val MAX_PARTICLES = 2400
        private const val FLOATS_PER_PARTICLE = 15

        private const val PARTICLE_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aOrigin;
layout(location = 1) in vec3 aVelocity;
layout(location = 2) in vec3 aColor;
layout(location = 3) in vec4 aParams; // spawnTime, life, baseSize, gravity
layout(location = 4) in vec2 aStyle;  // dragRate, mode (0 = additive, 1 = alpha smoke)

uniform mat4 uVp;
uniform float uTime;
uniform float uPointScale;
uniform float uPassMode;

out vec3 vColor;
out float vAlpha;
out float vSoftness;

void main() {
    float age = uTime - aParams.x;
    float life = aParams.y;
    float modeDiff = abs(aStyle.y - uPassMode);
    if (age < 0.0 || age >= life || modeDiff > 0.25) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        gl_PointSize = 0.0;
        vColor = vec3(0.0);
        vAlpha = 0.0;
        vSoftness = 0.5;
        return;
    }

    float tNorm = age / life;
    float k = max(aStyle.x, 0.001);
    float dragFactor = (1.0 - exp(-k * age)) / k;
    vec3 worldPos = aOrigin + aVelocity * dragFactor - vec3(0.0, 0.5 * aParams.w * age * age, 0.0);

    vec4 clipPos = uVp * vec4(worldPos, 1.0);
    if (clipPos.w <= 0.05) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        gl_PointSize = 0.0;
        vColor = vec3(0.0);
        vAlpha = 0.0;
        vSoftness = 0.5;
        return;
    }

    float isSmoke = step(0.5, aStyle.y);
    float sizeMul = mix(1.0 - 0.72 * tNorm, 0.65 + 1.15 * tNorm, isSmoke);
    float fadeIn = smoothstep(0.0, 0.08, tNorm);
    float fadeOut = mix(pow(1.0 - tNorm, 1.15), pow(1.0 - tNorm, 0.85) * 0.78, isSmoke);

    vColor = mix(aColor * (1.0 - 0.15 * tNorm), aColor, isSmoke);
    vAlpha = fadeIn * fadeOut;
    vSoftness = mix(0.05, 0.18, isSmoke);

    float dist = max(0.25, clipPos.w);
    gl_PointSize = clamp(aParams.z * sizeMul * uPointScale / dist, 1.5, 92.0);
    gl_Position = clipPos;
}
"""

        private const val PARTICLE_FRAG = """#version 300 es
precision mediump float;

in vec3 vColor;
in float vAlpha;
in float vSoftness;
out vec4 fragColor;

void main() {
    float d = length(gl_PointCoord - vec2(0.5));
    if (d > 0.5 || vAlpha <= 0.004) discard;
    float falloff = 1.0 - smoothstep(vSoftness, 0.5, d);
    fragColor = vec4(vColor, falloff * vAlpha);
}
"""
    }
}

object ShaderUtils {
    fun buildProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compile(GLES30.GL_VERTEX_SHADER, vertexSrc)
        val fs = compile(GLES30.GL_FRAGMENT_SHADER, fragmentSrc)
        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vs)
        GLES30.glAttachShader(program, fs)
        GLES30.glLinkProgram(program)
        val status = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(program)
            GLES30.glDeleteProgram(program)
            throw IllegalStateException("OpenGL ES 3.0 link failed: $log")
        }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        return program
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            throw IllegalStateException("OpenGL ES 3.0 shader compile failed: $log")
        }
        return shader
    }
}
